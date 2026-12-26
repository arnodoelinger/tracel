package com.tracel.platform.common.util.geometry

import kotlin.math.roundToInt

/**
 * A side of a block.
 */
public enum class Facing(public val modX: Int, public val modZ: Int) {
    NORTH(0, -1),
    EAST(1, 0),
    SOUTH(0, 1),
    WEST(-1, 0),
    UP(0, 0),
    DOWN(0, 0),
}

/**
 * Cardinal (or up / down) from recorded yaw / pitch. Hangings only accept these.
 */
public fun facingFromPose(yaw: Float, pitch: Float): Facing = when {
    pitch <= -45f -> Facing.UP
    pitch >= 45f -> Facing.DOWN
    else -> facingFromYaw(yaw)
}

/**
 * Nearest of North / South / East / West from yaw.
 *
 * Minecraft yaw 0 is South.
 */
public fun facingFromYaw(yaw: Float): Facing {
    val normalized = ((yaw % 360f) + 360f) % 360f
    return when ((normalized / 90f).roundToInt() % 4) {
        1 -> Facing.WEST
        2 -> Facing.NORTH
        3 -> Facing.EAST
        else -> Facing.SOUTH
    }
}
