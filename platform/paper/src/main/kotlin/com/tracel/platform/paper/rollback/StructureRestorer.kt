package com.tracel.platform.paper.rollback

import com.tracel.platform.paper.cartridges.common.atRest
import com.tracel.model.world.block.BlockDataKey
import com.tracel.platform.common.collection.CellSet
import java.util.UUID
import com.tracel.engine.rollback.SharedSink
import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.engine.rollback.structure.StructureRestoration
import com.tracel.engine.rollback.structure.StructureWorld
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.PreflightResult
import com.tracel.model.rollback.StructurePass
import com.tracel.model.rollback.StructureReport
import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.WorldId
import com.tracel.platform.paper.bukkit.rollback.structure.apply.*
import com.tracel.platform.paper.bukkit.rollback.structure.block.PasteShapes
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits
import com.tracel.platform.paper.bukkit.rollback.structure.region.claimGroups
import com.tracel.platform.paper.bukkit.rollback.structure.region.dispatchAt
import com.tracel.platform.paper.bukkit.rollback.structure.region.holdChunk
import com.tracel.platform.paper.bukkit.world.preflightWorlds
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.services.TracelServices
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.logging.Logger

/**
 * The server's hands for putting blocks back: loading chunks, hopping to the thread
 * that owns them, writing blocks, entities, fluid actions, redstone, etc.
 *
 * Grouping, claiming and retries are decided in [StructureRestoration].
 */
class StructureRestorer(internal val services: TracelServices) : StructureWorld {
    internal val logger = Logger.getLogger(StructureRestorer::class.java.name)

    override val fluidFreeze: FluidFreeze get() = services.restoring.fluidFreeze

    override fun preflight(steps: List<StructureStep>): PreflightResult {
        val worlds = ArrayList<WorldId>(2)
        var last: UUID? = null
        for (step in steps) {
            val uuid = step.at.world.uuid
            if (uuid == last) continue
            last = uuid
            if (worlds.none { it.uuid == uuid }) worlds += WorldId(uuid)
        }
        return preflightWorlds(worlds.asSequence())
    }

    override fun isLoaded(world: WorldId): Boolean = worldOf(world) != null

    override fun warm(step: StructureStep) {
        if (step !is StructureStep.SetBlock) return
        PasteShapes.of(step.target)
        PasteShapes.of(step.expected)
        ShapeTraits.of(step.target)
        ShapeTraits.of(step.expected)
    }

    override fun anchorOf(step: StructureStep): BlockPos = dispatchAt(step)

    override suspend fun hold(anchor: BlockPos): ChunkHold? = holdChunk(anchor)

    override suspend fun <T> onRegion(anchor: BlockPos, work: suspend () -> T): T =
        withContext(services.schedulers.region(HolderId.Block(anchor.world, anchor.x, anchor.y, anchor.z))) { work() }

    override fun claim(
        index: Int,
        groups: List<List<StructureStep>>,
        claimed: AtomicIntegerArray,
        ready: AtomicIntegerArray,
    ): List<StructureStep> = claimGroups(index, groups, claimed, ready)

    override suspend fun write(
        anchor: BlockPos,
        steps: List<StructureStep>,
        pass: StructurePass,
        deferred: SharedSink<StructureStep>,
    ): StructureReport? = applyGroup(
        anchor, rested(steps), pass.force, pass.keepCargoFor, pass.ledgerCargoFor, pass.ledgerHeldBy,
        pass.dumpHeldCargo, pass.driftOnly, deferred,
    )

    override suspend fun rescue(applied: List<StructureStep>) = rescuePlayers(applied)

    override suspend fun wake(cells: List<BlockPos>) = wakeCells(cells)

    override suspend fun settle(
        written: List<StructureStep>,
        asItStood: LookupRegion?,
        cells: Map<WorldId, CellSet>?,
    ) = settleWritten(written, asItStood, cells)

    override suspend fun wakeRedstone(positions: Sequence<BlockPos>) = wakeRedstoneAt(positions)
}

private fun rested(steps: List<StructureStep>): List<StructureStep> =
    if (steps.all { rested(it) === it }) steps else steps.map(::rested)

private fun rested(step: StructureStep): StructureStep {
    if (step !is StructureStep.SetBlock) return step
    val data = step.target.data.value
    val rest = atRest(data)
    return if (rest == data) step else step.copy(target = step.target.copy(data = BlockDataKey(rest)))
}
