package com.tracel.platform.paper.listener.support.cell

import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.util.concurrent.tickMap
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData

/**
 * Changes an entity's event already logged.
 */
internal object ChangeEcho {
    private const val TTL_TICKS = 5L

    private val logged = tickMap<BlockPos, String>(TTL_TICKS, 1_024)

    /**
     * An entity's event logged [block] becoming [after].
     *
     * Call while the block still stands.
     */
    fun logged(block: Block, after: BlockData) {
        logged.put(block.toBlockPos(), key(block.blockData, after))
    }

    /**
     * Whether [block] becoming [after] is the change
     * an entity's event just logged.
     */
    fun repeats(block: Block, after: BlockData): Boolean {
        if (logged.size == 0) return false
        val at = block.toBlockPos()
        val seen = logged[at] ?: return false
        if (seen != key(block.blockData, after)) return false
        logged.remove(at)
        return true
    }

    private fun key(before: BlockData, after: BlockData): String = before.asString + '>' + after.asString
}
