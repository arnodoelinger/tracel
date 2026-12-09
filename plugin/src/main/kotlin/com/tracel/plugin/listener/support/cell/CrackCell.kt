package com.tracel.plugin.listener.support.cell

import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos
import com.tracel.plugin.bukkit.block.cracksUnderfoot
import com.tracel.plugin.bukkit.block.toBlockPos
import com.tracel.plugin.util.concurrent.ExpiringMap
import org.bukkit.block.Block
import org.bukkit.block.BlockFace

/**
 * Who is cracking a patch of brittle ice.
 */
internal object CrackCell {
    private val NEIGHBOURS = BlockFace.entries.filter { it.isCartesian }
    private val crackers = ExpiringMap<BlockPos, HolderId>(TTL_MS, 4_096)

    private const val TTL_MS = 30_000L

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
