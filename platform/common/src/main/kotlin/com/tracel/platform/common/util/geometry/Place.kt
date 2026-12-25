package com.tracel.platform.common.util.geometry

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import kotlin.math.floor

/**
 * A point in a world, to the fraction of a block.
 */
public data class Place(val world: WorldId, val x: Double, val y: Double, val z: Double) {
    /**
     * The block this point is in.
     */
    public val block: BlockPos
        get() = BlockPos(world, floor(x).toInt(), floor(y).toInt(), floor(z).toInt())

    /**
     * How far [other] is, squared. Another world is nowhere near.
     */
    public fun distanceSq(other: Place): Double {
        if (world != other.world) return Double.MAX_VALUE
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz
    }
}

/**
 * The middle of this block.
 */
public val BlockPos.center: Place get() = Place(world, x + 0.5, y + 0.5, z + 0.5)
