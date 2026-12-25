package com.tracel.api.world

import com.tracel.api.Unstable
import java.util.*

/**
 * A block position, copied off the live world the moment it is made.
 *
 * It holds no `Block` and no `World`, so it is safe on any thread and outlives chunk unloads.
 *
 * To touch the real block again, ask `Tracel` to run on the region that owns it. Otherwise,
 * go fuck yourself.
 *
 * @since 1.0.x
 */
@Unstable
public data class BlockPlace(public val world: UUID, public val x: Int, public val y: Int, public val z: Int) {
    /**
     * The box of blocks within [radius] of this place.
     */
    public fun around(radius: Int): LookupArea = LookupArea.Around(this, radius)

    override fun toString(): String = "$x $y $z"
}
