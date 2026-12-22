package com.tracel.engine.rollback.structure.fluid

import com.tracel.engine.rollback.structure.space.groupByTile
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.eachBlock
import com.tracel.model.rollback.loose
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.model.world.packCell
import com.tracel.platform.common.collection.CellSet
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
    cells: Map<WorldId, CellSet>? = null,
    settle: suspend (
        at: BlockPos,
        index: Int,
        groups: List<List<StructureStep.SetBlock>>,
        claimed: AtomicIntegerArray,
        footprint: Map<WorldId, CellSet>,
    ) -> Unit,
) {
    @Suppress("UNCHECKED_CAST")
    val blocks = if (written.loose().all { it is StructureStep.SetBlock }) written as List<StructureStep.SetBlock>
    else written.filterIsInstance<StructureStep.SetBlock>()
    if (blocks.isEmpty()) return
    val footprint = cells ?: writtenCells(blocks)
    val groups = groupByTile(blocks) { it.at }
    val claimed = AtomicIntegerArray(groups.size)
    coroutineScope {
        groups.indices.map { index -> async { settle(groups[index].first().at, index, groups, claimed, footprint) } }
            .awaitAll()
    }
}

/**
 * The cells [steps] write blocks in, by world.
 */
public fun writtenCells(steps: List<StructureStep>): Map<WorldId, CellSet> {
    val byWorld = HashMap<WorldId, CellSet>()
    var last: WorldId? = null
    var cells = CellSet()
    steps.eachBlock { world, x, y, z, _, _ ->
        if (world != last) cells = byWorld.getOrPut(world) { CellSet() }
        last = world
        cells += packCell(x, y, z)
    }
    return byWorld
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
