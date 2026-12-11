package com.tracel.plugin.listener.support.cell

import com.tracel.model.world.BlockPos
import com.tracel.plugin.bukkit.bridge.block.toBlockPos
import com.tracel.plugin.util.concurrent.tickMap
import org.bukkit.block.Block
import java.util.*

/**
 * Who last clicked a dragon egg.
 */
internal object DragonEggCell {
    private const val TTL_TICKS = 100L

    private val byEgg = tickMap<BlockPos, UUID>(TTL_TICKS, 1_024)

    fun clicked(egg: Block, player: UUID) {
        byEgg.put(egg.toBlockPos(), player)
    }

    fun lastAt(egg: Block): UUID? = byEgg[egg.toBlockPos()]
}
