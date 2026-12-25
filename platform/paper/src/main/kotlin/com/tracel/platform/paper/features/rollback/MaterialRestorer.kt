package com.tracel.platform.paper.features.rollback

import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.ItemForms
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.log.WearLog
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.worldId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.*
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.material.HolderRun
import com.tracel.engine.rollback.material.MaterialRestoration
import com.tracel.engine.rollback.material.MaterialWorld
import com.tracel.engine.rollback.material.delivery.DeliveryQueue
import com.tracel.engine.rollback.material.delivery.PendingDeliveries
import com.tracel.engine.rollback.material.delivery.PendingWear
import com.tracel.engine.rollback.world.SharedSink
import com.tracel.engine.store.ContainerSlotLog
import com.tracel.platform.common.scheduler.TracelSchedulers
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.bukkit.rollback.material.MaterialRun
import com.tracel.platform.paper.bukkit.rollback.material.apply.applyWear
import com.tracel.platform.paper.bukkit.rollback.material.census.findVanished
import com.tracel.platform.paper.bukkit.rollback.material.census.locateDestinations
import com.tracel.platform.paper.bukkit.rollback.material.holder.contentsOf
import com.tracel.platform.paper.bukkit.rollback.material.holder.spawnReturnedDrops
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.bukkit.rollback.material.item.formsFor
import com.tracel.platform.paper.bukkit.rollback.material.spill.recordSpills
import com.tracel.platform.paper.bukkit.world.preflightWorlds
import com.tracel.platform.paper.features.addon.preflightAddons
import com.tracel.platform.paper.listener.support.drop.TrackedDrops
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.listener.support.guard.SelfManagedWorldGuard
import com.tracel.platform.paper.listener.support.guard.SpawnGuard
import com.tracel.platform.paper.services.TickGovernor
import com.tracel.platform.paper.util.whereabouts.EntityWhereabouts
import com.tracel.platform.paper.util.whereabouts.GroundWhereabouts
import kotlinx.coroutines.CoroutineScope
import java.util.*
import java.util.logging.Logger

/**
 * Inventories, entities that carry cargo, drops on the ground.
 *
 * Who gives, who takes and in what order is decided in [MaterialRestoration]. The same
 * for undo, and for wear on tools.
 */
class MaterialRestorer internal constructor(
    internal val plugin: TracelPlugin,
    internal val schedulers: TracelSchedulers,
    internal val scope: CoroutineScope,
    override val unit: UnitOfWork,
    internal val governor: TickGovernor,
    override val ledger: LotLedger,
    internal val wear: WearLog,
    internal val containerSlots: ContainerSlotLog,
    internal val itemForms: ItemForms,
    internal val jobs: RollbackJobs,
    internal val pendingDeliveries: PendingDeliveries,
    internal val pendingWear: PendingWear,
    internal val whereabouts: EntityWhereabouts,
    internal val groundWhereabouts: GroundWhereabouts,
    internal val selfManagedSpawns: SpawnGuard,
    internal val selfManagedWorld: SelfManagedWorldGuard,
    internal val frozen: FreezeGuard,
    internal val differ: SnapshotDiffer,
    internal val recorder: Recorder,
    internal val drops: TrackedDrops,
) : MaterialWorld {
    internal val logger = Logger.getLogger(MaterialRestorer::class.java.name)
    internal val restoration: MaterialRestoration = MaterialRestoration(this)
    internal val deliveries: DeliveryQueue = DeliveryQueue(
        unit = unit,
        deliveries = pendingDeliveries,
        wear = pendingWear,
        jobs = jobs,
        material = restoration,
        wears = WornStacks::wears,
    )

    override val preflights = listOf(PreflightCheck(::preflightAddons), PreflightCheck { preflightWorlds(it.keys.asSequence().mapNotNull(HolderId::worldId)) })

    override suspend fun vanished(holders: Set<HolderId>): Set<HolderId> = findVanished(holders)

    override suspend fun locate(deltas: Map<HolderId, Map<ItemKey, Long>>, respawning: Set<UUID>): EntityCensus =
        locateDestinations(deltas, respawning)

    override suspend fun contents(holders: Set<HolderId>): Map<HolderId, Map<ItemKey, Long>> = contentsOf(holders)

    override suspend fun forms(deltas: Map<HolderId, Map<ItemKey, Long>>): Map<ItemKey, ByteArray> = formsFor(deltas)

    override suspend fun record(spills: Collection<Spill>) {
        recordSpills(spills)
        groundWhereabouts.flush()
    }

    override fun begin(
        job: RollbackJobId,
        asOf: Long?,
        forms: Map<ItemKey, ByteArray>,
        gone: Set<HolderId>,
        census: EntityCensus,
        sink: SharedSink<Spill>,
    ): HolderRun = MaterialRun(
        restorer = this,
        job = job,
        asOf = asOf,
        forms = forms,
        gone = gone,
        census = census,
        sink = sink,
    )

    override suspend fun respawn(
        drops: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
        respawnAt: Map<HolderId.ItemEntity, HolderId>,
        forms: Map<ItemKey, ByteArray>,
        sink: SharedSink<Spill>,
    ): List<Pair<HolderId, ApplyResult>> = spawnReturnedDrops(drops, respawnAt, forms, sink)

    override suspend fun rewear(ends: List<WearEnd>, leaving: List<LotId>, asOf: Long) = applyWear(ends, leaving, asOf)
}
