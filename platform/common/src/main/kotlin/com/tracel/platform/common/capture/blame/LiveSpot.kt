package com.tracel.platform.common.capture.blame

import com.tracel.engine.model.world.BlockPos

/**
 * A block of the live world, as far as blame goes: where it is, what tick it is there,
 * and how it answers.
 */
public interface LiveSpot {
    public val at: BlockPos
    public val now: Long
    public val fluid: Fluid?
    public val lavaDelay: Int

    /**
     * How many ticks after a change beside it the game may have made this block answer.
     */
    public val answers: IntRange
    public val cracks: Boolean

    /**
     * The block [at].
     */
    public fun other(at: BlockPos): LiveSpot
}

public enum class Fluid {
    WATER,
    LAVA,
}

/**
 * The six blocks beside this one.
 */
public val BlockPos.around: List<BlockPos>
    get() = listOf(
        copy(z = z - 1),
        copy(x = x + 1),
        copy(z = z + 1),
        copy(x = x - 1),
        copy(y = y + 1),
        copy(y = y - 1),
    )
