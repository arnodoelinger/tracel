package com.tracel.api.world

import java.util.*

/**
 * A block position, copied off the live world the moment it is made.
 *
 * It holds no `Block` and no `World`, so it is safe on any thread and outlives chunk unloads.
 *
 * To touch the real block again, ask `Tracel` to run on the region that owns it. Otherwise,
 * go fuck yourself.
 *
 * @property world ID of the world it is in.
 * @property x block coordinate, west to east.
 * @property y block coordinate, height.
 * @property z block coordinate, north to south.
 *
 * @since 1.0.x
 */
public data class BlockPlace(public val world: UUID, public val x: Int, public val y: Int, public val z: Int) {
    /**
     * The box of blocks within [radius] of this place.
     *
     * @param radius how many blocks to go along each axis, up and down included; `0` is this block
     * alone.
     *
     * @throws IllegalArgumentException when [radius] is negative.
     */
    public fun around(radius: Int): LookupArea = LookupArea.Around(this, radius)

    override fun toString(): String = "$x $y $z"
}
