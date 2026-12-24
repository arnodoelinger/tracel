package com.tracel.platform.paper.listener.support.cell

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.cartridges.hazard.cracksUnderfoot
import com.tracel.platform.paper.util.concurrent.tickMap
import org.bukkit.block.Block
import org.bukkit.block.BlockFace

/**
 * Who is cracking a patch of brittle ice.
 */
internal object CrackCell {
    private val NEIGHBOURS = BlockFace.entries.filter { it.isCartesian }
    private val crackers = tickMap<BlockPos, HolderId>(TTL_TICKS, 4_096)

    private const val TTL_TICKS = 600L

    /**
     * [by] cracked [block].
     */
    fun cracked(block: Block, by: HolderId) {
        if (block.type.cracksUnderfoot()) crackers.put(block.toBlockPos(), by)
    }

    /**
     * Who is behind the crack or break at [block].
     */
    fun behind(block: Block): HolderId? {
        if (!block.type.cracksUnderfoot()) return null
        val at = block.toBlockPos()
        crackers[at]?.let { return it }
        for (face in NEIGHBOURS) {
            val by = crackers[block.getRelative(face).toBlockPos()] ?: continue
            crackers.put(at, by)
            return by
        }
        return null
    }
}
