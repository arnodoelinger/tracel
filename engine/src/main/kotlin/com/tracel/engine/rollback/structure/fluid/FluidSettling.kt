package com.tracel.engine.rollback.structure.fluid

import com.tracel.annotations.Unstable
import com.tracel.engine.rollback.structure.space.groupByTile
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.eachBlock
import com.tracel.model.rollback.parts
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.packCell
import com.tracel.platform.common.collection.CellSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicIntegerArray

@Unstable
private const val MANY = 100_000

/**
 * Wakes the fluids in and around everything a job wrote, once per place,
 * after the freeze is off. A block is [wet] if it has to do with fluids itself.
 */
public suspend fun settleWritten(
    written: List<StructureStep>,
    cells: Map<WorldId, CellSet>? = null,
    wet: (BlockShape) -> Boolean,
    settle: suspend (
        at: BlockPos,
        index: Int,
        groups: List<List<StructureStep.SetBlock>>,
        claimed: AtomicIntegerArray,
        footprint: Map<WorldId, CellSet>,
    ) -> Unit,
) {
    val blocks = Joined.of(written.parts().map { part ->
        part as? PackedBlocks ?: part.filterIsInstance<StructureStep.SetBlock>()
    })
    if (blocks.isEmpty()) return
    val footprint = cells ?: writtenCells(blocks)
    val tiles = groupByTile(blocks) { it.at }
    val groups = if (blocks.size < MANY) tiles else withContext(Dispatchers.Default) {
        tiles.map { tile -> async { tile.shore(footprint, wet) } }.awaitAll().filter { it.isNotEmpty() }
    }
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

private fun List<StructureStep.SetBlock>.shore(
    footprint: Map<WorldId, CellSet>,
    wet: (BlockShape) -> Boolean,
): List<StructureStep.SetBlock> = Joined.of(parts().map { part ->
    if (part !is PackedBlocks) return@map part
    val cells = footprint.getValue(part.world)
    val stays = BooleanArray(part.shapes.size) { wet(part.shapes[it]) }
    part.pick { stays[part.targetSlot(it)] || !cells.surrounds(part.x(it), part.y(it), part.z(it)) }
})
