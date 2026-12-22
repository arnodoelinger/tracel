package com.tracel.engine.rollback.structure.group

import com.tracel.engine.rollback.SharedSink
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.parts
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape

/**
 * Writes a group's blocks in an order that leaves each one something to hang on,
 * a slice of a tick at a time.
 *
 * Standing alone first, then what has its support already, then the rest by height:
 * up, then down, then whatever is left each time something new stands. What never
 * gets support is not written.
 */
public class BlockPlacer(
    private val owns: (BlockPos) -> Boolean,
    private val unsupported: (StructureStep.SetBlock) -> Boolean,
    private val write: (StructureStep.SetBlock) -> Unit,
    private val paste: TilePaste,
    private val weigh: (target: BlockShape, expected: BlockShape) -> Int,
    private val pace: suspend (weight: Int) -> Unit,
    private val deferred: SharedSink<StructureStep>,
) {
    /**
     * Places [layout]. The cells of the blocks that found nothing to hang on.
     */
    public suspend fun place(layout: GroupLayout): List<StructureStep.SetBlock> {
        val hanging = ArrayList<StructureStep.SetBlock>(layout.attached.size)
        val held = ArrayList<StructureStep.SetBlock>()
        for (step in layout.attached) {
            pace(1)
            if (unsupported(step)) held += step else hanging += step
        }
        for (list in arrayOf(layout.standalone, layout.cleared, hanging, layout.gravity)) for (part in list.parts()) {
            if (part is PackedBlocks) {
                var i = 0
                while (i < part.size) {
                    val end = paste.paste(part, i)
                    if (end == i) write(part[i])
                    pace(if (end - i > 1) end - i else weigh(part.target(i), part.expected(i)))
                    i = maxOf(end, i + 1)
                }
            } else for (step in part) {
                write(step)
                pace(weigh(step.target, step.expected))
            }
        }

        var waiting = sweep(heightOrder(held, descending = false))
        if (waiting.isNotEmpty()) waiting = sweep(heightOrder(waiting, descending = true))
        while (waiting.isNotEmpty()) {
            val ready = ArrayList<StructureStep.SetBlock>()
            val still = ArrayList<StructureStep.SetBlock>()
            for (step in waiting) {
                pace(1)
                if (owns(step.at) && !unsupported(step)) ready += step else still += step
            }
            if (ready.isEmpty()) break
            for (step in ready) {
                write(step)
                pace(weigh(step.target, step.expected))
            }
            waiting = still
        }
        return waiting
    }

    private suspend fun sweep(steps: List<StructureStep.SetBlock>): List<StructureStep.SetBlock> {
        val left = ArrayList<StructureStep.SetBlock>()
        for (step in steps) {
            if (!owns(step.at)) {
                deferred += step
                continue
            }
            if (unsupported(step)) left += step else write(step)
            pace(weigh(step.target, step.expected))
        }
        return left
    }

    private suspend fun heightOrder(steps: List<StructureStep.SetBlock>, descending: Boolean): List<StructureStep.SetBlock> {
        val byHeight = HashMap<Int, MutableList<StructureStep.SetBlock>>()
        for (step in steps) {
            pace(1)
            byHeight.getOrPut(step.at.y) { ArrayList() } += step
        }
        val heights = if (descending) byHeight.keys.sortedDescending() else byHeight.keys.sorted()
        val out = ArrayList<StructureStep.SetBlock>(steps.size)
        for (y in heights) {
            pace(1)
            out += byHeight.getValue(y)
        }
        return out
    }
}

/**
 * Writes blocks that take nothing out of the ordinary, as many at once as it can.
 */
public fun interface TilePaste {
    /**
     * Writes [tile] from block [from] on and says where it stopped.
     * At [from] itself, that block was left alone and has to go the long way.
     */
    public fun paste(tile: PackedBlocks, from: Int): Int
}
