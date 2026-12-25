package com.tracel.platform.common.capture.blame

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.tick.tickMap

/**
 * Who is cracking a patch of brittle ice.
 */
public object CrackCell {
    private val crackers = tickMap<BlockPos, HolderId>(TTL_TICKS, 4_096)

    private const val TTL_TICKS = 600L

    /**
     * [by] cracked the block here.
     */
    public fun cracked(spot: LiveSpot, by: HolderId) {
        if (spot.cracks) crackers.put(spot.at, by)
    }

    /**
     * Who is behind the crack or break here.
     */
    public fun behind(spot: LiveSpot): HolderId? {
        if (!spot.cracks) return null
        crackers[spot.at]?.let { return it }
        val by = spot.at.around.firstNotNullOfOrNull { crackers[it] } ?: return null
        crackers.put(spot.at, by)
        return by
    }
}
