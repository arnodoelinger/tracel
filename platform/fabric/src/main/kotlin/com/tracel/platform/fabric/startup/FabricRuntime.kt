package com.tracel.platform.fabric.startup

import com.tracel.api.admin.AutoPurgeStatus
import com.tracel.api.admin.PurgeCategory
import com.tracel.api.admin.StoreStatus
import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.lifecycle.Background
import com.tracel.platform.common.lifecycle.Lifecycle
import com.tracel.platform.common.maintenance.AutoPurge
import com.tracel.platform.common.maintenance.PurgeGate
import com.tracel.platform.common.monitoring.DiskGuard
import com.tracel.platform.common.monitoring.LAG_PROBE_MILLIS
import com.tracel.platform.common.monitoring.StorageGuard
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.monitoring.WriteRate
import com.tracel.platform.common.startup.Opening
import com.tracel.platform.common.startup.backgroundFailures
import com.tracel.platform.common.startup.prepare
import com.tracel.platform.common.startup.stopIfDies
import com.tracel.platform.common.util.units.instant
import com.tracel.platform.common.util.units.millisSince
import com.tracel.platform.fabric.capture.BlockCapture
import com.tracel.platform.fabric.capture.BlockWatch
import com.tracel.platform.fabric.server.FabricPlatform
import com.tracel.platform.fabric.server.FabricSchedulers
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.InterruptedImport
import com.tracel.storage.admin.StoredCounters
import com.tracel.storage.admin.StoredStoreAdmin
import com.tracel.storage.capture.CaptureDrainer
import com.tracel.storage.capture.CaptureGate
import com.tracel.storage.format.StoreFormat
import com.tracel.storage.history.StoredWorldLog
import net.minecraft.server.MinecraftServer
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*

private const val WRITE_RATE_SAMPLE_MILLIS = 5_000L

/**
 * Opens the history and puts `Tracel` together. Throws if the server must not run with it.
 */
internal fun enableTracel(server: MinecraftServer, platform: FabricPlatform): FabricRuntime {
    val opening = platform.prepare()
    val storage = TracelStorage.open(platform.database, opening.settings.store)
    InterruptedImport.pending(storage)?.let { pending ->
        platform.logger.info("Finishing the import of ${pending.file}, which was cut short.")
        InterruptedImport.resume(storage)
        platform.logger.info("Import finished.")
    }
    val outcome = StoreFormat.ensure(storage)
    if (outcome.migrated) platform.logger.info("Migrated the database from format ${outcome.from} to ${outcome.to}.")

    val runtime = FabricRuntime(
        server = server,
        platform = platform,
        opening = opening,
        storage = storage,
    )
    runtime.start()
    platform.logger.info("Tracel ${platform.version} enabled.")
    return runtime
}

/**
 * Everything `Tracel` is made of while a server runs, put together in the order it depends on each other.
 */
internal class FabricRuntime(
    private val server: MinecraftServer,
    private val platform: FabricPlatform,
    private val opening: Opening,
    private val storage: TracelStorage,
) {
    private val settings = opening.settings

    // Storage
    private val unit: UnitOfWork = storage
    private val counters = StoredCounters(storage)
    private val worldLog = StoredWorldLog(storage)
    private val store = StoredStoreAdmin(storage)

    // Threads
    private val schedulers = FabricSchedulers(server, storage.dispatcher)
    private val scope = CoroutineScope(SupervisorJob() + schedulers.async + platform.backgroundFailures())
    // Writes that did not fit. Not in the scope above: they are waited for, not called off
    private val spilled = CoroutineScope(SupervisorJob() + schedulers.async + platform.backgroundFailures())

    // Capture
    private val ignored = Ignored(settings.logging, ::playerName)
    private val worldCapture = WorldRecorder(worldLog, counters::nextSeqRange)
    private val entityCapture = EntityCaptureQueue(worldCapture, unit, waits = { store.writesStopped != null })
    private val blocks = BlockCapture(
        gate = CaptureGate(storage.ring),
        logging = settings.logging,
        ignored = ignored,
        spill = ::spill,
    )
    // Nothing moves items here yet, so nothing of them can come out of the ring
    private val drainer = CaptureDrainer(
        storage = storage,
        ring = storage.ring,
        interning = storage.interning,
        sink = { _, _ -> error("Items are not logged on Fabric yet.") },
        releaseSink = { _, _, _ -> error("Items are not logged on Fabric yet.") },
        worldSink = { edits -> worldCapture.record(edits) },
        rawWorldSink = { raw -> worldLog.appendRaw(raw, counters::nextSeqRange) },
    )

    // Upkeep
    private val autoPurge = AutoPurge(
        store = store,
        gate = PurgeGate { false },
        purging = AtomicBoolean(false),
        scope = scope,
        logger = platform.logger,
        settings = settings.autoPurge,
        flushCapture = ::flush,
    )
    private val writeRate = WriteRate(total = { counters.seqIssued })
    @Volatile
    private var drain: Job? = null
    private val back = Lifecycle(platform.logger, Background(scope), autoPurge)

    /**
     * From here on history is written.
     */
    fun start() {
        // Not in the scope of the rest: it is the last thing to stop
        val draining = drainer.start(spilled)
        drain = draining
        platform.stopIfDies(draining, "capture drain")
        BlockWatch.blocks = blocks
        back.start()
        val _ = DiskGuard.start(platform, scope)
        val _ = StorageGuard.start(
            platform = platform,
            scope = scope,
            store = store,
            entities = entityCapture,
        )
        val _ = scope.launch {
            while (isActive) {
                writeRate.sample()
                Telemetry.backlog(store.capture.backlog)
                delay(WRITE_RATE_SAMPLE_MILLIS.milliseconds)
            }
        }
    }

    /**
     * Stops writing history, and waits [timeoutMillis] at most for what is under way.
     *
     * Says whether everything made it.
     */
    fun close(timeoutMillis: Long): Boolean {
        BlockWatch.blocks = null
        return store.closeAfter(timeoutMillis) {
            back.stop()
            val _ = flush()
            spilled.cancel()
        }
    }

    /**
     * How the store is doing.
     */
    suspend fun status(): StoreStatus {
        val report = withContext(Dispatchers.IO) { store.report() }
        val disk = platform.database.toFile()
        val started = System.nanoTime()
        val applied = store.capture.awaitApplied(LAG_PROBE_MILLIS)
        val purge = autoPurge.settings
        return StoreStatus(
            at = Instant.now(),
            blockRows = report.blockRows,
            itemRows = report.itemRows,
            eventRows = report.eventRows,
            oldest = instant(report.oldestMillis),
            databaseBytes = report.liveBytes,
            diskFree = disk.usableSpace,
            diskTotal = disk.totalSpace,
            queued = store.capture.backlog.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            writesPerSecond = writeRate.perSecond(),
            rollbacks = emptyList(),
            autoPurge = AutoPurgeStatus(
                enabled = purge.enabled,
                interval = Duration.ofMillis(purge.intervalMillis),
                keep = purge.keep.entries.associate { [category, keep] ->
                    PurgeCategory.valueOf(category.name) to keep?.let(Duration::ofMillis)
                },
                last = instant(autoPurge.lastMillis),
            ),
            lagMillis = if (applied) millisSince(started) else LAG_PROBE_MILLIS,
            lagBeyondProbe = !applied,
            mspt = server.averageTickTimeNanos / 1_000_000.0,
            forwardCompatible = opening.forwardCompatible,
            format = store.formatVersion,
            writesStopped = instant(store.writesStopped?.since),
        )
    }

    private suspend fun flush(): Boolean {
        // The drain itself never ends
        spilled.coroutineContext.job.children.filter { it !== drain }.toList().forEach { it.join() }
        return drainer.drainThrough()
    }

    private fun spill(edits: BlockEdits) {
        val _ = spilled.launch { unit.atomically { worldCapture.record(edits) } }
    }

    private fun playerName(uuid: UUID): String? =
        server.playerList.getPlayer(uuid)?.gameProfile?.name
            ?: server.services().nameToIdCache().get(uuid).orElse(null)?.name
}
