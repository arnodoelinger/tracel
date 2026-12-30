package com.tracel.platform.common.api

import com.tracel.api.admin.*
import com.tracel.api.result.Result
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescue
import com.tracel.engine.log.foreign.NoRoomForImport
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.rollback.job.RollbackSlot
import com.tracel.engine.store.admin.PurgeFilter
import com.tracel.engine.store.admin.PurgeSpec
import com.tracel.engine.store.admin.StoppedByRequest
import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.engine.store.admin.StoreLocks
import com.tracel.platform.common.capture.CaptureBacklog
import com.tracel.platform.common.maintenance.AutoPurge
import com.tracel.platform.common.maintenance.PurgeGate
import com.tracel.platform.common.monitoring.LAG_PROBE_MILLIS
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.monitoring.WriteRate
import com.tracel.platform.common.server.Platform
import com.tracel.platform.common.util.units.instant
import com.tracel.platform.common.util.units.millisSince
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import com.tracel.api.admin.PurgeCategory as ApiCategory
import com.tracel.api.admin.PurgeTally as ApiTally
import com.tracel.engine.store.admin.ExportSummary as StoredExport
import com.tracel.engine.store.admin.PurgeCategory as StoredCategory
import com.tracel.engine.store.admin.PurgeReport as StoredReport

private const val GATE_POLL_MILLIS = 500L
private const val SNAPSHOT_SUFFIX = ".tracel"

/**
 * [Admin] over the store, for one plugin or for the commands:
 * `/tracel data` and `/tracel status` run through this too.
 *
 * What it destroys is written to the server log with [signer]'s name.
 */
public class TracelAdmin(
    private val platform: Platform,
    private val store: StoreAdmin,
    private val differ: SnapshotDiffer,
    private val captures: CaptureBacklog,
    private val slot: RollbackSlot,
    private val purgeGate: PurgeGate,
    private val purging: AtomicBoolean,
    private val autoPurge: AutoPurge,
    private val writeRate: WriteRate,
    override val exportDirectory: Path,
    private val forwardCompatible: Boolean,
    private val locks: StoreLocks,
    private val signer: String,
    private val alive: () -> Boolean = { true },
    migration: (claim: () -> Boolean, release: () -> Unit) -> Migration = { _, _ -> NoMigration },
) : Admin {
    override val storeBytes: Long get() = store.liveBytes

    override val migration: Migration = migration(::claim, ::release)

    override suspend fun status(): Result<StoreStatus, AdminError> = guarded { Result.Ok(read()) }

    override suspend fun previewPurge(request: PurgeRequest): Result<PurgeReport, AdminError> = guarded {
        val _ = captures.flush()
        Result.Ok(shown(store.previewPurge(specOf(request))))
    }

    override suspend fun purge(
        request: PurgeRequest,
        onStart: () -> Unit,
        onWait: () -> Unit,
    ): Result<PurgeReport, AdminError> = exclusive {
        onStart()
        platform.logger.info("$signer purges ${request.categories.joinToString { it.name.lowercase() }}.")
        purgeGate.awaitIdle(onWait)
        val _ = captures.flush()
        val report = store.purgeSome(specOf(request)) { slice -> purgeGate.slice(slice = slice) }
        Result.Ok(shown(report))
    }

    override suspend fun purgeEverything(onWait: () -> Unit): Result<PurgeSummary, AdminError> = exclusive {
        platform.logger.info("$signer purges all history.")
        var told = false
        while (!slot.claim()) {
            if (!told) onWait()
            told = true
            delay(GATE_POLL_MILLIS.milliseconds)
        }
        try {
            (val rows, val bytes, val oldest, val newest) = store.purgeAll()
            differ.forgetAll()
            captures.forgetAll()
            Result.Ok(PurgeSummary(rows, bytes, instant(oldest), instant(newest)))
        } finally {
            slot.release()
        }
    }

    override suspend fun export(stopped: () -> Boolean): Result<TransferSummary, AdminError> = guarded {
        val name = "database-%s.tracel".format(LocalDateTime.now().format(STAMP))
        transfer { store.exportTo(exportDirectory.resolve(name), stopped) }
    }

    @Suppress("BlockingMethodInNonBlockingContext")
    override suspend fun snapshot(name: String): Result<Snapshot, AdminError> = guarded {
        val file = snapshotFile(name) ?: return@guarded Result.Error(AdminError.BadName(name))
        Result.Ok(Snapshot(name, file, runCatching { Files.size(file) }.getOrDefault(0L)))
    }

    override suspend fun importSnapshot(
        name: String,
        control: ImportControl,
        onStart: () -> Unit,
    ): Result<TransferSummary, AdminError> {
        if (!alive()) return Result.Error(AdminError.Revoked)
        val file = snapshotFile(name) ?: return Result.Error(AdminError.BadName(name))
        if (!claim()) return Result.Error(AdminError.Busy)
        if (!slot.claim()) {
            release()
            return Result.Error(AdminError.Busy)
        }
        try {
            onStart()
            platform.logger.info("$signer replaces the history with $name.")
            val done = transfer { store.importFrom(file, control::stopRequested, control::commit) }
            if (done is Result.Ok) differ.forgetAll()
            return done
        } finally {
            slot.release()
            release()
        }
    }

    private fun claim(): Boolean = purging.compareAndSet(false, true)

    private fun release() = purging.set(false)

    private suspend fun <T> exclusive(work: suspend () -> Result<T, AdminError>): Result<T, AdminError> {
        if (!alive()) return Result.Error(AdminError.Revoked)
        if (!claim()) return Result.Error(AdminError.Busy)
        return try {
            fail(work)
        } finally {
            release()
        }
    }

    private suspend fun <T> guarded(work: suspend () -> Result<T, AdminError>): Result<T, AdminError> =
        if (alive()) fail(work) else Result.Error(AdminError.Revoked)

    private suspend fun <T> fail(work: suspend () -> Result<T, AdminError>): Result<T, AdminError> =
        rescue({ failure -> Result.Error(errorOf(failure)) }) { work() }

    private suspend fun transfer(work: suspend () -> StoredExport): Result<TransferSummary, AdminError> =
        rescue({ failure -> Result.Error(errorOf(failure)) }) {
            (val rows, val bytes, val file, val oldest, val newest) = work()
            Result.Ok(TransferSummary(rows, bytes, file, instant(oldest), instant(newest)))
        }

    private fun errorOf(failure: Exception): AdminError = when (failure) {
        is StoppedByRequest -> AdminError.Stopped
        is AccessDeniedException, is ReadOnlyFileSystemException -> AdminError.Denied(exportDirectory)
        is NoSuchFileException -> AdminError.NoSuchFile(failure.file.substringAfterLast('/'))
        is FileSystemException if failure.reason?.contains("No space left") == true -> AdminError.NoSpace
        is NoRoomForImport -> AdminError.NoRoom
        else -> {
            Telemetry.error(failure)
            platform.logger.failed("Admin call by $signer failed", failure)
            AdminError.Failed(failure.messageOrName())
        }
    }

    private fun snapshotFile(name: String): Path? {
        if (name.isBlank() || !name.endsWith(SNAPSHOT_SUFFIX)) return null
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return null
        val candidate = exportDirectory.resolve(name).normalize()
        if (candidate.parent != exportDirectory.normalize()) return null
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
        (val blockRows, val itemRows, val eventRows, val oldestMillis, val liveBytes) = withContext(Dispatchers.IO) { store.report() }
        val database = platform.database.toFile()

        // What waits right now, before the wait below changes it
        val queued =
            captures.owed + store.capture.backlog.coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt()

        // How late the queue is how long it takes to empty
        val started = System.nanoTime()
        val applied = withTimeoutOrNull(LAG_PROBE_MILLIS.milliseconds) { store.capture.awaitApplied(LAG_PROBE_MILLIS) } == true
        val left = (LAG_PROBE_MILLIS - millisSince(started)).coerceAtLeast(1)
        val settled = withTimeoutOrNull(left.milliseconds) { captures.await(left) } == true
        val took = millisSince(started)
        val beyond = !applied || !settled
        val lag = if (beyond) LAG_PROBE_MILLIS else took

        (val enabled, val intervalMillis, val keep1 = keep) = autoPurge.settings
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
            writesPerSecond = writeRate.perSecond(),
            rollbacks = slot.applying,
            autoPurge = AutoPurgeStatus(
                enabled,
                Duration.ofMillis(intervalMillis),
                keep1.entries.associate { [category, keep] ->
                    ApiCategory.valueOf(category.name) to keep?.let(Duration::ofMillis)
                },
                instant(autoPurge.lastMillis),
            ),
            lagMillis = lag,
            lagBeyondProbe = beyond,
            mspt = platform.mspt,
            forwardCompatible = forwardCompatible,
            format = store.formatVersion,
            writesStopped = instant(store.writesStopped?.since),
            encrypted = locks.encrypted,
            mirror = locks.mirror?.let { platform.database.resolveSibling(it).toAbsolutePath().normalize() },
        )
    }

    companion {
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")
    }
}

private object NoMigration : Migration {
    override fun locate(): Result<MigrationSource, AdminError> = Result.Error(AdminError.NoSource)

    override suspend fun outlook(source: MigrationSource): Result<MigrationOutlook, AdminError> = Result.Error(AdminError.NoSource)

    override suspend fun run(
        source: MigrationSource,
        stop: () -> Boolean,
        onStart: () -> Unit,
        onWait: () -> Unit,
        progress: (done: Long, of: Long) -> Unit,
    ): Result<MigrationOutcome, AdminError> = Result.Error(AdminError.NoSource)
}
