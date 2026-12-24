package com.tracel.platform.paper.listener.support.cell

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.util.concurrent.tickMap
import org.bukkit.block.Block

/**
 * Who fired a dispenser, by the cell in front of it, where the mob from its spawn egg appears.
 */
internal object DispenseCell {
    private const val TTL_TICKS = 40L

    private val byCell = tickMap<BlockPos, HolderId>(TTL_TICKS, 4_096)

    fun fired(front: Block, by: HolderId) {
        byCell.put(front.toBlockPos(), by)
    }

    fun at(cell: Block): HolderId? = byCell[cell.toBlockPos()]
}
