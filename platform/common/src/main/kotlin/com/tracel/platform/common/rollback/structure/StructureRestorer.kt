package com.tracel.platform.common.rollback.structure

import com.tracel.engine.common.CellSet
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.PreflightResult
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureReport
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.WorldMissing
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.engine.rollback.structure.StructureWorld
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.engine.rollback.structure.group.claimOwned
import com.tracel.engine.rollback.world.SharedSink
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.rollback.block.atRest
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.items.take
import com.tracel.platform.common.rollback.structure.rescue.Rescue
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.scheduler.TracelSchedulers
import com.tracel.platform.common.tick.Throttle
import com.tracel.platform.common.tick.TickBudgets
import com.tracel.platform.common.tick.TickGovernor
import com.tracel.platform.common.tick.throttled
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.logging.Logger

/**
 * Puts blocks and entities back: loads chunks, hops to the thread that owns them, writes.
 *
 * Grouping, claiming and retries are decided in [StructureRestoration].
 */
public class StructureRestorer(
    internal val server: LiveServer,
    internal val schedulers: TracelSchedulers,
    internal val scope: CoroutineScope,
    internal val governor: TickGovernor,
    internal val whereabouts: EntityWhereabouts,
    internal val spawns: SpawnGuard,
    internal val written: SelfManagedWorldGuard,
    override val fluidFreeze: FluidFreeze,
) : StructureWorld<WriteGroup> {
    internal val logger = Logger.getLogger(StructureRestorer::class.java.name)
    private val rescue = Rescue(this)

    override fun preflight(steps: List<StructureStep>): PreflightResult {
        val worlds = LinkedHashSet<WorldId>(2)
        for (part in steps.parts()) for ((at) in if (part is PackedBlocks) part.take(1) else part) worlds += at.world
        return server.preflight(worlds.asSequence())
    }

    override fun isLoaded(world: WorldId): Boolean = server.world(world) != null

    override fun nameOf(world: WorldId): String? = server.world(world)?.name

    override fun warm(shape: BlockShape) {
        val _ = shape.traits
    }

    override fun anchorOf(step: StructureStep): BlockPos = placeOf(step)
    override suspend fun hold(anchor: BlockPos): ChunkHold? {
        val world = server.world(anchor.world) ?: return null
        val cx = anchor.x shr TILE_SHIFT
        val cz = anchor.z shr TILE_SHIFT
        if (!world.isLoaded(cx, cz)) world.load(cx, cz)
        return world.hold(cx, cz)
    }

    override fun prepare(steps: List<StructureStep>): WriteGroup = writeGroupOf(server, rested(steps))

    override suspend fun <T> onRegion(anchor: BlockPos, work: suspend () -> T): T =
        withContext(schedulers.region(HolderId.Block(anchor))) { work() }

    override fun claim(
        index: Int,
        groups: List<List<StructureStep>>,
        claimed: AtomicIntegerArray,
        ready: AtomicIntegerArray,
    ): List<Int> = claimGroups(index, groups, claimed, ready)

    override suspend fun write(
        anchor: BlockPos,
        groups: List<WriteGroup>,
        pass: StructurePass,
        deferred: SharedSink<StructureStep>,
    ): StructureReport? = inTurns(anchor, written) { throttle, world ->
        StructureRun(
            restorer = this,
            throttle = throttle,
            world = world,
            group = groups.joined(),
            pass = pass,
            deferred = deferred,
            tracker = RollbackTracker.here(),
        ).run()
    }

    override suspend fun rescue(applied: List<StructureStep>): Unit = rescue.after(applied)

    /**
     * Checks a player who logged out inside what a rollback has since written.
     */
    public suspend fun rescueJoined(player: UUID): Unit = rescue.joined(player)

    override suspend fun wake(cells: List<BlockPos>): Unit = wakeCells(cells)
    override suspend fun settle(written: List<StructureStep>, asItStood: LookupRegion?, cells: Map<WorldId, CellSet>?): Unit =
        settleFluids(written, asItStood, cells)

    override suspend fun wakeRedstone(positions: Sequence<BlockPos>): Unit = wakeRedstoneAt(positions)
}

/**
 * Refuses if one of [worlds] is not loaded.
 */
internal fun LiveServer.preflight(worlds: Sequence<WorldId>): PreflightResult =
    worlds.distinct().firstOrNull { world(it) == null }?.let(::WorldMissing) ?: PreflightResult.Ok

/**
 * Runs [work] on the thread that owns the chunk [at], inside the tick's budget.
 * With [writes], whatever the world does meanwhile is ours. `null` if the world
 * is not loaded.
 */
internal suspend fun <T : Any> StructureRestorer.inTurns(
    at: BlockPos,
    writes: SelfManagedWorldGuard = SelfManagedWorldGuard(),
    work: suspend (Throttle, LiveWorld) -> T,
): T? {
    val world = server.world(at.world) ?: return null
    return withContext(schedulers.region(HolderId.Block(at))) {
        governor.throttled(at.world, at.x shr TILE_SHIFT, at.z shr TILE_SHIFT, writes) { work(it, world) }
    }
}

/**
 * Where [step] is done now: a boat may have sailed off.
 */
internal fun StructureRestorer.placeOf(step: StructureStep): BlockPos =
    if (step is StructureStep.RemoveEntity) whereabouts.at(step.entity)?.pos ?: step.at else step.at

/**
 * Claims every group this thread owns, for as long as the tick has budget.
 * Where one thread owns every world, what is claimed together is still written
 * into one: only the world of group [index] counts.
 */
internal fun <T : StructureStep> StructureRestorer.claimGroups(
    index: Int,
    groups: List<List<T>>,
    claimed: AtomicIntegerArray,
    ready: AtomicIntegerArray? = null,
): List<Int> {
    val budget = TickBudgets.here()
    budget?.begin()
    try {
        val world = placeOf(groups[index].first()).world
        val live = server.world(world) ?: return emptyList()
        return claimOwned(index, groups, claimed, ready, { budget?.exhausted() == true }) { step ->
            val at = placeOf(step)
            at.world == world && live.owns(at.x shr TILE_SHIFT, at.z shr TILE_SHIFT)
        }
    } finally {
        budget?.end()
    }
}

private fun rested(steps: List<StructureStep>): List<StructureStep> = Joined.of(steps.parts().map { part ->
    when {
        part is PackedBlocks -> part.withTargets(::rested)
        part.all { rested(it) === it } -> part
        else -> part.map(::rested)
    }
})

private fun rested(step: StructureStep): StructureStep {
    if (step !is StructureStep.SetBlock) return step
    val rest = rested(step.target)
    return if (rest === step.target) step else step.copy(target = rest)
}

private fun rested(shape: BlockShape): BlockShape {
    val rest = atRest(shape.data.value)
    return if (rest == shape.data.value) shape else shape.copy(data = BlockDataKey(rest))
}
