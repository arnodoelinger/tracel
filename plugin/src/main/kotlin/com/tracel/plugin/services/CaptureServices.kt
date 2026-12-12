package com.tracel.plugin.services

import com.tracel.engine.capture.material.CaptureCoordinator
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.capture.material.WearCapture
import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.capture.world.WorldCaptureCoordinator
import com.tracel.plugin.bukkit.item.Experience
import com.tracel.plugin.bukkit.shadow.GenesisAudit
import com.tracel.plugin.bukkit.shadow.UnseenChanges
import com.tracel.plugin.capture.MaterialCapture
import com.tracel.plugin.capture.PendingCaptures
import com.tracel.plugin.capture.ShapeCapture
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Entity

/**
 * The write path of the log: what listeners hand over, and the queues that carry it to storage.
 */
class CaptureServices(private val services: TracelServices) {
    private val storage = services.storage

    val differ: SnapshotDiffer = SnapshotDiffer { holder ->
        storage.ledger.totalsAt(holder).filterKeys { !Experience.isExperience(it) }.mapValues { it.value.raw }
    }
    val shape: ShapeCapture = ShapeCapture(services)
    val material: MaterialCapture = MaterialCapture(services)
    val capture: CaptureCoordinator =
        CaptureCoordinator(storage.ledger, storage.log, storage.counters::nextTxnId, storage.counters::nextSeq)
    val wearCapture: WearCapture =
        WearCapture(storage.repo, storage.log, storage.wear, storage.counters::nextTxnId, storage.counters::nextSeq)
    val worldCapture: WorldCaptureCoordinator =
        WorldCaptureCoordinator(storage.worldLog, storage.counters::nextSeq, storage.counters::nextSeqRange)
    val entityCapture: EntityCaptureQueue =
        EntityCaptureQueue(worldCapture, storage.unit, waits = { storage.store.writesStopped != null })
    val pendingCaptures: PendingCaptures = PendingCaptures()
    var flushCapture: suspend () -> Boolean = { true }

    internal val unseen: UnseenChanges? =
        if (services.logging.blocks && services.logging.unseen) UnseenChanges.of(services) else null

    internal val genesis: GenesisAudit? =
        if (services.logging.blocks && services.logging.predates) GenesisAudit.of(services) else null

    /**
     * Hands [work] to storage in one transaction; a flush waits for it.
     */
    fun write(work: suspend () -> Unit) {
        pendingCaptures.launch(services.scope) { services.atomically { work() } }
    }

    /**
     * Runs [work] on the region that owns [at]; a flush waits for it.
     */
    fun later(at: Location, ticks: Long = 1L, work: () -> Unit) {
        val owed = pendingCaptures.owe()
        try {
            Bukkit.getRegionScheduler().runDelayed(services.plugin, at, { owed.run(work) }, ticks)
        } catch (e: Throwable) {
            owed.release()
            throw e
        }
    }

    /**
     * Runs [work] on the scheduler of [entity].
     */
    fun later(entity: Entity, ticks: Long = 1L, gone: () -> Unit = {}, work: () -> Unit) {
        val owed = pendingCaptures.owe()
        val scheduled = entity.scheduler.runDelayed(services.plugin, { owed.run(work) }, { gone(); owed.release() }, ticks)
        if (scheduled == null) {
            gone()
            owed.release()
        }
    }
}
