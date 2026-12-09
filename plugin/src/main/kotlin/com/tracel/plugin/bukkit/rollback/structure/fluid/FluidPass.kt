
package com.tracel.plugin.bukkit.rollback.structure.fluid

import com.tracel.annotations.Throttled
import com.tracel.engine.log.lookup.LookupRegion
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.engine.rollback.structure.space.groupByTile
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.model.world.packCell
import com.tracel.plugin.cartridges.fluid.holdsFreeFluid
import com.tracel.plugin.rollback.structure.StructureRestorer
import com.tracel.plugin.rollback.structure.claim
import com.tracel.plugin.services.TracelServices
import com.tracel.plugin.services.monitoring.Throttle
import com.tracel.plugin.util.collection.LongHashSet
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.bukkit.World

/**
 * Wakes the fluids in and around everything a job wrote, once per region,
 * after the freeze is off.
 */
internal suspend fun StructureRestorer.settleWritten(written: List<StructureStep>, asItStood: LookupRegion?) {
    val blocks = written.filterIsInstance<StructureStep.SetBlock>()
    if (blocks.isEmpty()) return
    val footprint = HashMap<WorldId, LongHashSet>()
    for (step in blocks) {
        (val world, val x, val y, val z) = step.at
        footprint.getOrPut(world) { LongHashSet(blocks.size) } += packCell(x, y, z)
    }
    val groups = groupByTile(blocks) { it.at }
    val claimed = AtomicIntegerArray(groups.size)
    coroutineScope {
        groups.indices.map { index ->
            async { settleGroup(
                at = groups[index].first().at,
                index = index,
                groups = groups,
                claimed = claimed,
                footprint = footprint,
                asItStood = asItStood
            ) }
        }.awaitAll()
    }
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
    footprint: Map<WorldId, LongHashSet>,
    asItStood: LookupRegion?,
) {
    val mine = claim(index, groups, claimed)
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
internal suspend fun StructureRestorer.wakeCells(cells: List<BlockPos>) {
    if (cells.isEmpty()) return
    coroutineScope {
        groupByTile(cells) { it }.map { group -> async { wakeGroup(group.first(), services, group) } }.awaitAll()
    }
}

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
