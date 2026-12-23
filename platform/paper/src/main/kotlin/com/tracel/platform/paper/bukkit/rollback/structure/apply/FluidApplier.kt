package com.tracel.platform.paper.bukkit.rollback.structure.apply

import com.tracel.annotations.Throttled
import com.tracel.engine.rollback.structure.fluid.settleWritten
import com.tracel.engine.rollback.structure.fluid.wakeByPlace
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape
import com.tracel.platform.common.collection.CellSet
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits.Trait
import com.tracel.platform.paper.bukkit.rollback.structure.fluid.ChunkOwnershipCache
import com.tracel.platform.paper.bukkit.rollback.structure.fluid.fluidTickSafely
import com.tracel.platform.paper.bukkit.rollback.structure.fluid.wakeFluids
import com.tracel.platform.paper.bukkit.rollback.structure.region.claimGroups
import com.tracel.platform.paper.cartridges.fluid.holdsFreeFluid
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.platform.paper.services.TracelServices
import com.tracel.platform.paper.services.monitoring.Throttle
import org.bukkit.World
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * Wakes the fluids in and around everything a job wrote, once per region,
 * after the freeze is off.
 */
internal suspend fun StructureRestorer.settleWritten(
    written: List<StructureStep>,
    asItStood: LookupRegion?,
    cells: Map<WorldId, CellSet>?,
) =
    settleWritten(written, cells, ::isWet) { at, index, groups, claimed, footprint ->
        settleGroup(
            at = at,
            index = index,
            groups = groups,
            claimed = claimed,
            footprint = footprint,
            asItStood = asItStood,
        )
    }

/**
 * What one `Folia` region thread wakes of the groups it can claim: the fluids in and beside them.
 */
@Throttled
internal suspend fun StructureRestorer.settleGroup(
    throttle: Throttle,
    world: World,
    index: Int,
    groups: List<List<StructureStep.SetBlock>>,
    claimed: AtomicIntegerArray,
    footprint: Map<WorldId, CellSet>,
    asItStood: LookupRegion?,
) {
    val mine = Joined.of(claimGroups(index, groups, claimed).map(groups::get))
    if (mine.isEmpty()) return
    val ownership = ChunkOwnershipCache(world)
    wakeFluids(
        world = world,
        steps = mine,
        footprint = footprint.getValue(WorldId(world.uid)),
        asItStood = asItStood,
        owns = ownership,
        throttle = throttle,
        afterHop = ownership::clear
    )
}

/**
 * One fluid tick for each of [cells] the freeze stopped mid-move,
 * on the region that owns it, flag down.
 */
internal suspend fun StructureRestorer.wakeCells(cells: List<BlockPos>) =
    wakeByPlace(cells) { group -> wakeGroup(group.first(), services, group) }

@Throttled
internal suspend fun wakeGroup(throttle: Throttle, world: World, services: TracelServices, group: List<BlockPos>) {
    (val x, val z) = group.first()
    if (!world.isChunkLoaded(x shr 4, z shr 4)) return
    for ((val x1 = x, val y, val z1 = z) in group) {
        throttle.yieldIfSpent()
        val block = world.getBlockAt(x1, y, z1)
        if (block.holdsFreeFluid()) block.fluidTickSafely()
    }
}

private fun isWet(shape: BlockShape): Boolean = ShapeTraits.of(shape).let { Trait.TOUCHES_FLUID in it || Trait.FEEDS_BUBBLES in it }
