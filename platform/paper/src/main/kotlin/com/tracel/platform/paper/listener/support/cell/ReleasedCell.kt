package com.tracel.platform.paper.listener.support.cell

import com.destroystokyo.paper.event.block.BlockDestroyEvent
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.util.concurrent.tickSet
import org.bukkit.block.Block

/**
 * Cells whose drop a specific listener already opened a claim window for, so the catch-all
 * [BlockDestroyEvent] does not open a second one for the same block.
 */
internal object ReleasedCell {
    private const val TTL_TICKS = 20L

    private val cells = tickSet<BlockPos>(TTL_TICKS)

    /**
     * @return `true` the first time [block] is claimed within the window.
     */
    fun claim(block: Block): Boolean = cells.add(block.toBlockPos())
}
