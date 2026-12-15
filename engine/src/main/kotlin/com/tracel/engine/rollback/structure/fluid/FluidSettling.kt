package com.tracel.engine.rollback.structure.fluid

import com.tracel.engine.rollback.structure.space.groupByTile
import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.model.world.packCell
import com.tracel.platform.common.collection.LongHashSet
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * Wakes the fluids in and around everything a job wrote, once per place,
 * after the freeze is off.
 */
public suspend fun settleWritten(
    written: List<StructureStep>,
    settle: suspend (
        at: BlockPos,
        index: Int,
        groups: List<List<StructureStep.SetBlock>>,
        claimed: AtomicIntegerArray,
        footprint: Map<WorldId, LongHashSet>,
    ) -> Unit,
) {
    @Suppress("UNCHECKED_CAST")
    val blocks = if (written.all { it is StructureStep.SetBlock }) written as List<StructureStep.SetBlock>
    else written.filterIsInstance<StructureStep.SetBlock>()
    if (blocks.isEmpty()) return
    val footprint = HashMap<WorldId, LongHashSet>()
    for (step in blocks) {
        (val world, val x, val y, val z) = step.at
        footprint.getOrPut(world) { LongHashSet(blocks.size) } += packCell(x, y, z)
    }
    val groups = groupByTile(blocks) { it.at }
    val claimed = AtomicIntegerArray(groups.size)
    coroutineScope {
        groups.indices.map { index -> async { settle(groups[index].first().at, index, groups, claimed, footprint) } }
            .awaitAll()
    }
}

/**
 * One call of [wake] for each place [cells] are in.
 */
public suspend fun wakeByPlace(cells: List<BlockPos>, wake: suspend (List<BlockPos>) -> Unit) {
    if (cells.isEmpty()) return
    coroutineScope {
        groupByTile(cells) { it }.map { group -> async { wake(group) } }.awaitAll()
    }
}
