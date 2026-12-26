package com.tracel.platform.common.capture.blame

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.tick.tickMap

/**
 * Who fired a dispenser, by the cell in front of it, where what it lets out appears.
 */
public object DispenseCell {
    private val byCell = tickMap<BlockPos, HolderId>(TTL_TICKS, 4_096)

    private const val TTL_TICKS = 40L

    public fun fired(front: BlockPos, by: HolderId) {
        byCell.put(front, by)
    }

    public fun at(cell: BlockPos): HolderId? = byCell[cell]
}
