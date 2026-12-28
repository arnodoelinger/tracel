package com.tracel.platform.common.rollback.items

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.ledger.ItemForms
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.log.WearLog
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.worldId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.ApplyResult
import com.tracel.engine.model.rollback.EntityCensus
import com.tracel.engine.model.rollback.PreflightCheck
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.Spill
import com.tracel.engine.model.rollback.WearEnd
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.material.HolderRun
import com.tracel.engine.rollback.material.MaterialRestoration
import com.tracel.engine.rollback.material.MaterialWorld
import com.tracel.engine.rollback.material.delivery.DeliveryQueue
import com.tracel.engine.rollback.material.delivery.Handouts
import com.tracel.engine.rollback.material.delivery.PendingDeliveries
import com.tracel.engine.rollback.material.delivery.PendingWear
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.world.SharedSink
import com.tracel.engine.store.ContainerSlotLog
import com.tracel.platform.common.api.addon.preflightAddons
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.material.PendingItemForms
import com.tracel.platform.common.rollback.structure.preflight
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.scheduler.TracelSchedulers
import com.tracel.platform.common.server.game
import com.tracel.platform.common.tick.ENTITY_WEIGHT
import com.tracel.platform.common.tick.TickGovernor
import com.tracel.platform.common.tick.throttled
import com.tracel.platform.common.util.geometry.regionKey
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.time.Duration
import java.util.UUID

// Some disks keep the time of a file to two seconds
private const val CLOCK_STEP = 2_000L

/**
 * Inventories, entities that carry cargo, drops on the ground.
 *
 * Who gives, who takes and in what order is decided in [MaterialRestoration]. The same
 * for undo, and for wear on tools.
 */
public class MaterialRestorer(
    internal val server: LiveServer,
    internal val schedulers: TracelSchedulers,
    internal val governor: TickGovernor,
    override val unit: UnitOfWork,
    override val ledger: LotLedger,
    override val handouts: Handouts,
    internal val containerSlots: ContainerSlotLog,
    internal val whereabouts: EntityWhereabouts,
    internal val groundWhereabouts: GroundWhereabouts,
    internal val written: SelfManagedWorldGuard,
    internal val spawns: SpawnGuard,
    internal val differ: SnapshotDiffer,
    scope: CoroutineScope,
    frozen: FreezeGuard,
    recorder: Recorder,
    pendingDeliveries: PendingDeliveries,
    pendingWear: PendingWear,
    wear: WearLog,
    jobs: RollbackJobs,
    private val itemForms: ItemForms,
) : MaterialWorld {
    public val restoration: MaterialRestoration = MaterialRestoration(this)
    internal val spills = Spills(scope, unit, recorder, frozen, spawns, groundWhereabouts)
    internal val deliveries = Deliveries(
        restorer = this,
        scope = scope,
        queue = DeliveryQueue(
            unit = unit,
            deliveries = pendingDeliveries,
            wear = pendingWear,
            jobs = jobs,
            material = restoration,
            wears = game::wears,
        ),
        owed = pendingDeliveries,
        wear = pendingWear,
    )
    private val census = Census(this)
    private val rewearing = Rewearing(this, wear)

    // What a job took out, for the drops it lays down last
    private val worn: Cache<RollbackJobId, WornStacks> = Caffeine.newBuilder().expireAfterWrite(WORN_KEPT).build()
    override val preflights: List<PreflightCheck<Deltas>> = listOf(
        PreflightCheck(::preflightAddons),
        PreflightCheck { server.preflight(it.keys.asSequence().mapNotNull(HolderId::worldId)) },
    )

    /**
     * Hands [player] whatever was queued for them while they were offline.
     */
    public suspend fun deliver(player: UUID): Unit = deliveries.deliver(player)
    override suspend fun vanished(holders: Set<HolderId>): Set<HolderId> = census.vanished(holders)
    override suspend fun locate(deltas: Deltas, respawning: Set<UUID>): EntityCensus = census.locate(deltas, respawning)
    override suspend fun named(holders: Collection<HolderId>): Map<HolderId, String> = census.named(holders)
    override suspend fun contents(holders: Set<HolderId>): Deltas = census.contents(holders)

    override suspend fun forms(deltas: Deltas): Map<ItemKey, ByteArray> {
        val decorated = deltas.values.flatMap { it.keys }.filter { it.decoration != null }.distinct()
        if (decorated.isEmpty()) return emptyMap()
        val stored = unit.atomically {
            buildMap { for (key in decorated) itemForms.get(key.decoration!!)?.let { put(key, it) } }
        }
        return decorated.mapNotNull { key ->
            (stored[key] ?: PendingItemForms.find(key.decoration!!))?.let { key to it }
        }.toMap()
    }

    override suspend fun record(spills: Collection<Spill>) {
        if (spills.isNotEmpty()) this.spills.recorded()
        groundWhereabouts.flush()
    }

    override fun savedBefore(player: UUID, millis: Long): Boolean {
        val world = server.worlds.firstOrNull() ?: return false
        val savedAt = PlayerSaves.savedAt(world.level, player) ?: return false
        return savedAt < millis - CLOCK_STEP
    }

    override fun begin(
        job: RollbackJobId,
        undo: Boolean,
        asOf: Long?,
        forms: Map<ItemKey, ByteArray>,
        gone: Set<HolderId>,
        census: EntityCensus,
        sink: SharedSink<Spill>,
    ): HolderRun = MaterialRun(
        restorer = this,
        job = job,
        undo = undo,
        asOf = asOf,
        gone = gone,
        census = census,
        locator = this.census,
        exchange = Exchange(server, forms, WornStacks().also { worn.put(job, it) }),
        sink = sink,
    )

    override suspend fun respawn(
        job: RollbackJobId,
        drops: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
        respawnAt: Map<HolderId.ItemEntity, HolderId>,
        forms: Map<ItemKey, ByteArray>,
        sink: SharedSink<Spill>,
    ): List<Pair<HolderId, ApplyResult>> {
        val exchange = Exchange(server, forms, worn.asMap().remove(job) ?: WornStacks())
        return Piles(this, exchange, sink).respawn(drops, respawnAt)
    }

    override suspend fun rewear(ends: List<WearEnd>, leaving: List<LotId>, asOf: Long): Unit =
        rewearing.rewear(ends, leaving, asOf)

    companion {
        private val WORN_KEPT = Duration.ofMinutes(5)
    }
}

/**
 * What a turn over one holder came to; what it throws is a failure of that holder alone.
 */
internal suspend fun judged(work: suspend () -> ApplyResult): ApplyResult =
    rescueAll({ failure -> ApplyResult.Failed(failure.messageOrName()) }) { work() }

/**
 * Goes over [all], every region at once, each in turns of its own.
 */
internal suspend fun <T, R> MaterialRestorer.byRegion(
    all: Collection<T>,
    at: (T) -> BlockPos,
    weight: Int = ENTITY_WEIGHT,
    one: suspend (LiveWorld, T) -> R,
): List<R> = coroutineScope {
    all.groupBy { at(it).regionKey() }.values.map { group -> async { inTurns(group, at, weight, one) } }.awaitAll().flatten()
}

private suspend fun <T, R> MaterialRestorer.inTurns(
    group: List<T>,
    at: (T) -> BlockPos,
    weight: Int,
    one: suspend (LiveWorld, T) -> R,
): List<R> {
    val first = at(group.first())
    val world = server.world(first.world) ?: return emptyList()
    val cx = first.x shr TILE_SHIFT
    val cz = first.z shr TILE_SHIFT
    val _ = world.load(cx, cz)
    return withContext(schedulers.region(HolderId.Block(first))) {
        governor.throttled(first.world, cx, cz) { throttle ->
            group.map {
                throttle.yieldIfSpent(weight)
                if (world.owns(cx, cz)) one(world, it)
                else throttle.elsewhere(schedulers.region(HolderId.Block(first)), cx, cz) { one(world, it) }
            }
        }
    }
}
