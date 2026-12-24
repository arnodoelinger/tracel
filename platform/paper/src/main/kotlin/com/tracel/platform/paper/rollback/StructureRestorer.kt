package com.tracel.platform.paper.rollback

import com.tracel.engine.common.CellSet
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.PreflightResult
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureReport
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.engine.rollback.structure.StructureRestoration
import com.tracel.engine.rollback.structure.StructureWorld
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.engine.rollback.world.SharedSink
import com.tracel.platform.common.scheduler.TracelSchedulers
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.bukkit.rollback.structure.WriteGroup
import com.tracel.platform.paper.bukkit.rollback.structure.apply.*
import com.tracel.platform.paper.bukkit.rollback.structure.block.PasteShapes
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits
import com.tracel.platform.paper.bukkit.rollback.structure.joined
import com.tracel.platform.paper.bukkit.rollback.structure.region.claimGroups
import com.tracel.platform.paper.bukkit.rollback.structure.region.dispatchAt
import com.tracel.platform.paper.bukkit.rollback.structure.region.holdChunk
import com.tracel.platform.paper.bukkit.rollback.structure.writeGroupOf
import com.tracel.platform.paper.bukkit.world.preflightWorlds
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.cartridges.common.atRest
import com.tracel.platform.paper.listener.support.guard.SelfManagedWorldGuard
import com.tracel.platform.paper.listener.support.guard.SpawnGuard
import com.tracel.platform.paper.services.monitoring.TickGovernor
import com.tracel.platform.paper.util.whereabouts.EntityWhereabouts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.logging.Logger

/**
 * The server's hands for putting blocks back: loading chunks, hopping to the thread
 * that owns them, writing blocks, entities, fluid actions, redstone, etc.
 *
 * Grouping, claiming and retries are decided in [StructureRestoration].
 */
class StructureRestorer(
    internal val plugin: TracelPlugin,
    internal val schedulers: TracelSchedulers,
    internal val scope: CoroutineScope,
    internal val governor: TickGovernor,
    internal val whereabouts: EntityWhereabouts,
    internal val selfManagedSpawns: SpawnGuard,
    internal val selfManagedWorld: SelfManagedWorldGuard,
    override val fluidFreeze: FluidFreeze,
) : StructureWorld<WriteGroup> {
    internal val logger = Logger.getLogger(StructureRestorer::class.java.name)

    override fun preflight(steps: List<StructureStep>): PreflightResult {
        val worlds = ArrayList<WorldId>(2)
        var last: UUID? = null
        for (part in steps.parts()) for ((at) in if (part is PackedBlocks) part.take(1) else part) {
            val uuid = at.world.uuid
            if (uuid == last) continue
            last = uuid
            if (worlds.none { it.uuid == uuid }) worlds += WorldId(uuid)
        }
        return preflightWorlds(worlds.asSequence())
    }

    override fun isLoaded(world: WorldId): Boolean = worldOf(world) != null

    override fun warm(shape: BlockShape) {
        PasteShapes.of(shape)
        ShapeTraits.of(shape)
    }

    override fun anchorOf(step: StructureStep): BlockPos = dispatchAt(step)

    override suspend fun hold(anchor: BlockPos): ChunkHold? = holdChunk(anchor)

    override fun prepare(steps: List<StructureStep>): WriteGroup = writeGroupOf(rested(steps))

    override suspend fun <T> onRegion(anchor: BlockPos, work: suspend () -> T): T =
        withContext(schedulers.region(HolderId.Block(anchor.world, anchor.x, anchor.y, anchor.z))) { work() }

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
    ): StructureReport? = applyGroup(
        anchor, groups.joined(), pass.force, pass.keepCargoFor, pass.ledgerCargoFor, pass.ledgerHeldBy,
        pass.dumpHeldCargo, pass.driftOnly, deferred,
    )

    override suspend fun rescue(applied: List<StructureStep>) = rescuePlayers(applied)

    override suspend fun wake(cells: List<BlockPos>) = wakeCells(cells)

    override suspend fun settle(
        written: List<StructureStep>,
        asItStood: LookupRegion?,
        cells: Map<WorldId, CellSet>?,
    ) = settleWritten(written, asItStood, cells)

    /**
     * Checks a player who logged out inside what a rollback has since written.
     */
    suspend fun rescueJoined(player: UUID) = checkJoined(player)

    override suspend fun wakeRedstone(positions: Sequence<BlockPos>) = wakeRedstoneAt(positions)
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
