package com.tracel.platform.common.capture.material.drop

import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.tick.tickSet

/**
 * Cells whose drop somebody already opened a claim window for, so nobody opens a second one for the same block.
 */
public object ReleasedCell {
    private const val TTL_TICKS = 20L

    private val cells = tickSet<BlockPos>(TTL_TICKS)

    /**
     * @return `true` the first time the block [at] is claimed within the window.
     */
    public fun claim(at: BlockPos): Boolean = cells.add(at)
}
