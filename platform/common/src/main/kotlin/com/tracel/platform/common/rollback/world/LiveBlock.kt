package com.tracel.platform.common.rollback.world

import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.block.traitsOf
import com.tracel.platform.common.rollback.items.Slots

/**
 * A block as it stands in the world now, for the thread that owns it.
 */
public interface LiveBlock {
    public val data: String // Its state, written the way the game does
    public val shape: BlockShape // With what is written on it, without what is inside
    public val hasTile: Boolean
    public val onlyTicks: Boolean // All it keeps besides its state are clocks: a furnace, a campfire
    public val keepsFire: Boolean // A fire here burns forever
    public val hurts: Boolean // Whoever stands in or on it
    public val letsThrough: Boolean
    public val boxes: List<Box>
    public val slots: Slots?
    public val wholeSlots: Slots?

    /**
     * Whether [data] would stay here, and not pop off the first time the game looks at it.
     */
    public fun bears(data: String): Boolean

    /**
     * Sets the state. Its neighbors hear of it only with [physics].
     */
    public fun put(data: String, physics: Boolean = false)

    /**
     * Sets the state and what is written on it. Nobody hears of it.
     */
    public fun put(shape: BlockShape)

    /**
     * Shows everyone near what is inside now.
     */
    public fun showSlots()

    public fun tick()

    public fun tickFluid()
}

public val LiveBlock.isLiquid: Boolean get() = traits.let { BlockTrait.WATER in it || BlockTrait.LAVA in it }
