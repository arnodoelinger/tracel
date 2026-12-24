package com.tracel.engine.rollback.structure.group

import com.tracel.engine.model.world.block.BlockShape

/**
 * What a group's order depends on in a block, as the game tells it.
 */
public interface BlockFacts {
    /**
     * Nothing in its cell.
     */
    public fun isEmpty(shape: BlockShape): Boolean

    /**
     * Needs nothing around it to stay where it is.
     */
    public fun standsAlone(shape: BlockShape): Boolean

    /**
     * Falls when nothing holds it.
     */
    public fun hasGravity(shape: BlockShape): Boolean

    /**
     * Fills its cell: what hangs there has to go.
     */
    public fun isSolid(shape: BlockShape): Boolean

    /**
     * Lies on the ground and needs the ground below to be what it was.
     */
    public fun isSnow(shape: BlockShape): Boolean
}
