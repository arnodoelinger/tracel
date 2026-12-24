package com.tracel.engine.rollback.structure.group

import com.tracel.engine.model.rollback.PackedBlocks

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
