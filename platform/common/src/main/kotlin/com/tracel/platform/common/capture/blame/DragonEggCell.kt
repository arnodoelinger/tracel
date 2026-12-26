package com.tracel.platform.common.capture.blame

import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.tick.tickMap
import java.util.*

/**
 * Who last clicked a dragon egg.
 */
public object DragonEggCell {
    private val byEgg = tickMap<BlockPos, UUID>(TTL_TICKS, 1_024)

    private const val TTL_TICKS = 100L

    public fun clicked(egg: BlockPos, player: UUID) {
        byEgg.put(egg, player)
    }

    public fun lastAt(egg: BlockPos): UUID? = byEgg[egg]
}
