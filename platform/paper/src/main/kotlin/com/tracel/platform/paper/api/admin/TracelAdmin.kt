package com.tracel.platform.paper.api.admin

import com.tracel.api.admin.Admin
import com.tracel.api.admin.AdminError
import com.tracel.api.admin.AutoPurgeStatus
import com.tracel.api.admin.ImportControl
import com.tracel.api.admin.Migration
import com.tracel.api.admin.PurgeCategory as ApiCategory
import com.tracel.api.admin.PurgeReport
import com.tracel.api.admin.PurgeRequest
import com.tracel.api.admin.PurgeSummary
import com.tracel.api.admin.PurgeTally as ApiTally
import com.tracel.api.admin.Snapshot
import com.tracel.api.admin.StoreStatus
import com.tracel.api.admin.TransferSummary
import com.tracel.api.result.Res
import com.tracel.engine.log.foreign.NoRoomForImport
import com.tracel.engine.store.ExportSummary as StoredExport
import com.tracel.engine.store.PurgeCategory as StoredCategory
import com.tracel.engine.store.PurgeFilter
import com.tracel.engine.store.PurgeReport as StoredReport
import com.tracel.engine.store.PurgeSpec
import com.tracel.engine.store.StoppedByRequest
import com.tracel.model.world.WorldId
import com.tracel.platform.common.failure.failed
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.common.failure.rescue
import com.tracel.platform.paper.listener.support.entity.LiveProjectile
import com.tracel.platform.paper.listener.support.lectern.LecternPages
import com.tracel.platform.paper.services.TracelServices
import com.tracel.platform.paper.services.monitoring.LAG_PROBE_MILLIS
import com.tracel.platform.paper.services.monitoring.Telemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.bukkit.Bukkit
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.ReadOnlyFileSystemException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.milliseconds

private const val GATE_POLL_MILLIS = 500L
private const val SNAPSHOT_SUFFIX = ".tracel"

/**
 * [Admin] over the store, for one plugin or for the commands:
 * `/tracel data` and `/tracel status` run through this too.
 *
 * What it destroys is written to the server log with [signer]'s name.
 */
internal class TracelAdmin(
    private val services: TracelServices,
    private val signer: String,
    private val alive: () -> Boolean = { true },
) : Admin {
    override val exportDirectory: Path get() = services.exportDirectory

    override val storeBytes: Long get() = services.storage.store.liveBytes

    override val migration: Migration by lazy { CoreProtectMigration(services, signer, alive, ::claim, ::release) }

    override suspend fun status(): Res<StoreStatus, AdminError> = guarded { Res.Ok(read()) }

    override suspend fun previewPurge(request: PurgeRequest): Res<PurgeReport, AdminError> = guarded {
        val _ = services.capturing.flushCapture()
        Res.Ok(shown(services.storage.store.previewPurge(specOf(request))))
    }

    override suspend fun purge(
        request: PurgeRequest,
        onStart: () -> Unit,
        onWait: () -> Unit,
    ): Res<PurgeReport, AdminError> = exclusive {
        onStart()
        services.plugin.logger.info("$signer purges ${request.categories.joinToString { it.name.lowercase() }}.")
        services.purgeGate.awaitIdle(onWait)
        val _ = services.capturing.flushCapture()
        val report = services.storage.store.purgeSome(specOf(request)) { slice -> services.purgeGate.slice(slice = slice) }
        Res.Ok(shown(report))
    }

    override suspend fun purgeEverything(onWait: () -> Unit): Res<PurgeSummary, AdminError> = exclusive {
        services.plugin.logger.info("$signer purges all history.")
        var told = false
        while (!services.restoring.composite.claimGate()) {
            if (!told) onWait()
            told = true
            delay(GATE_POLL_MILLIS.milliseconds)
        }
        try {
            (val rows, val bytes, val oldest, val newest) = services.storage.store.purgeAll()
            services.capturing.differ.forgetAll()
            LecternPages.forgetAll()
            LiveProjectile.forgetAll()
            Res.Ok(PurgeSummary(rows, bytes, instant(oldest), instant(newest)))
        } finally {
            services.restoring.composite.releaseGate()
        }
    }

    override suspend fun export(stopped: () -> Boolean): Res<TransferSummary, AdminError> = guarded {
        val name = "database-%s.tracel".format(LocalDateTime.now().format(STAMP))
        transfer { services.storage.store.exportTo(services.exportDirectory.resolve(name), stopped) }
    }

    @Suppress("BlockingMethodInNonBlockingContext")
    override suspend fun snapshot(name: String): Res<Snapshot, AdminError> = guarded {
        val file = snapshotFile(name) ?: return@guarded Res.Err(AdminError.BadName(name))
        Res.Ok(Snapshot(name, file, runCatching { Files.size(file) }.getOrDefault(0L)))
    }

    override suspend fun importSnapshot(
        name: String,
        control: ImportControl,
        onStart: () -> Unit,
    ): Res<TransferSummary, AdminError> {
        if (!alive()) return Res.Err(AdminError.Revoked)
        val file = snapshotFile(name) ?: return Res.Err(AdminError.BadName(name))
        if (!claim()) return Res.Err(AdminError.Busy)
        if (!services.restoring.composite.claimGate()) {
            release()
            return Res.Err(AdminError.Busy)
        }
        try {
            onStart()
            services.plugin.logger.info("$signer replaces the history with $name.")
            val done = transfer { services.storage.store.importFrom(file, control::stopRequested, control::commit) }
            if (done is Res.Ok) services.capturing.differ.forgetAll()
            return done
        } finally {
            services.restoring.composite.releaseGate()
            release()
        }
    }

    private fun claim(): Boolean = services.purging.compareAndSet(false, true)

    private fun release() = services.purging.set(false)

    private suspend fun <T> exclusive(work: suspend () -> Res<T, AdminError>): Res<T, AdminError> {
        if (!alive()) return Res.Err(AdminError.Revoked)
        if (!claim()) return Res.Err(AdminError.Busy)
        return try {
            fail(work)
        } finally {
            release()
        }
    }

    private suspend fun <T> guarded(work: suspend () -> Res<T, AdminError>): Res<T, AdminError> =
        if (alive()) fail(work) else Res.Err(AdminError.Revoked)

    private suspend fun <T> fail(work: suspend () -> Res<T, AdminError>): Res<T, AdminError> =
        rescue({ failure -> Res.Err(errorOf(failure)) }) { work() }

    private suspend fun transfer(work: suspend () -> StoredExport): Res<TransferSummary, AdminError> =
        rescue({ failure -> Res.Err(errorOf(failure)) }) {
            (val rows, val bytes, val file, val oldest, val newest) = work()
            Res.Ok(TransferSummary(rows, bytes, file, instant(oldest), instant(newest)))
        }

    private fun errorOf(failure: Exception): AdminError = when (failure) {
        is StoppedByRequest -> AdminError.Stopped
        is AccessDeniedException, is ReadOnlyFileSystemException -> AdminError.Denied(services.exportDirectory)
        is NoSuchFileException -> AdminError.NoSuchFile(failure.file.substringAfterLast('/'))
        is FileSystemException if failure.reason?.contains("No space left") == true -> AdminError.NoSpace
        is NoRoomForImport -> AdminError.NoRoom
        else -> {
            Telemetry.error(failure)
            services.plugin.logger.failed("Admin call by $signer failed", failure)
            AdminError.Failed(failure.messageOrName())
        }
    }

    private fun snapshotFile(name: String): Path? {
        if (name.isBlank() || !name.endsWith(SNAPSHOT_SUFFIX)) return null
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return null
        val candidate = services.exportDirectory.resolve(name).normalize()
        if (candidate.parent != services.exportDirectory.normalize()) return null
        return candidate.takeIf { Files.isRegularFile(it) }
    }

    private fun specOf(request: PurgeRequest): PurgeSpec = PurgeSpec(
        request.categories.mapTo(HashSet()) { StoredCategory.valueOf(it.name) },
        PurgeFilter(request.before?.toEpochMilli(), request.world?.let(::WorldId), request.player),
    )

    private fun shown(stored: StoredReport): PurgeReport = PurgeReport(
        stored.tallies.entries.associate { [category, tally] ->
            ApiCategory.valueOf(category.name) to ApiTally(tally.total, tally.matched, tally.rows, tally.bytes)
        },
        instant(stored.oldest),
        instant(stored.newest),
    )

    private suspend fun read(): StoreStatus {
        (val blockRows, val itemRows, val eventRows, val oldestMillis, val liveBytes) = withContext(Dispatchers.IO) { services.storage.store.report() }
        val database = services.plugin.dataFolder.resolve("database")

        // What waits right now, before the wait below changes it
        val queued =
            services.capturing.pendingCaptures.owedNow() + services.storage.store.capture.backlog.coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt()

        // How late the queue is how long it takes to empty
        val started = System.nanoTime()
        val applied = withTimeoutOrNull(LAG_PROBE_MILLIS.milliseconds) { services.storage.store.capture.awaitApplied(LAG_PROBE_MILLIS) } == true
        val left = (LAG_PROBE_MILLIS - (System.nanoTime() - started) / 1_000_000).coerceAtLeast(1)
        val settled = withTimeoutOrNull(left.milliseconds) { services.capturing.pendingCaptures.await(left) } == true
        val took = (System.nanoTime() - started) / 1_000_000
        val beyond = !applied || !settled
        val lag = if (beyond) LAG_PROBE_MILLIS else took

        (val enabled, val intervalMillis, val keep1 = keep) = services.purgeSettings
        return StoreStatus(
            at = Instant.now(),
            blockRows = blockRows,
            itemRows = itemRows,
            eventRows = eventRows,
            oldest = instant(oldestMillis),
            databaseBytes = liveBytes,
            diskFree = database.usableSpace,
            diskTotal = database.totalSpace,
            queued = queued,
            writesPerSecond = services.writeRate.perSecond(),
            rollbacks = services.restoring.composite.activeRollbacks,
            autoPurge = AutoPurgeStatus(
                enabled,
                Duration.ofMillis(intervalMillis),
                keep1.entries.associate { [category, keep] ->
                    ApiCategory.valueOf(category.name) to keep?.let(Duration::ofMillis)
                },
                instant(services.lastPurgeMillis),
            ),
            lagMillis = lag,
            lagBeyondProbe = beyond,
            mspt = runCatching { Bukkit.getAverageTickTime() }.getOrNull(),
            forwardCompatible = services.forwardCompatible,
            format = services.storage.store.formatVersion,
            writesStopped = instant(services.storage.store.writesStopped?.since),
        )
    }

    companion {
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")
    }
}

/**
 * Converts a millisecond count to an [Instant] if it is non-`null`.
 */
internal fun instant(millis: Long?): Instant? = millis?.let(Instant::ofEpochMilli)
