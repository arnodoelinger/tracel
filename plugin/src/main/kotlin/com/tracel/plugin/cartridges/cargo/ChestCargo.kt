package com.tracel.plugin.cartridges.cargo

import com.tracel.annotations.Unstable
import com.tracel.plugin.bukkit.ledger.CargoSlots
import com.tracel.plugin.bukkit.ledger.CargoSurface
import com.tracel.plugin.bukkit.ledger.InventorySlots
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
import org.bukkit.block.Chest
import org.bukkit.block.data.type.Chest as ChestData

/**
 * Half of a double chest.
 *
 * @see Chest
 */
internal object ChestHalfCargo : CargoSurface {
    override fun of(state: BlockState): CargoSlots? {
        if (state !is Chest) return null
        return InventorySlots(state.blockInventory)
    }
}

/**
 * The other half of a large chest.
 *
 * @see ChestData
 */
internal object DoubleChest {
    fun partner(block: Block): Block? {
        val data = block.blockData as? ChestData ?: return null
        val face = turn(data.facing, clockwise = data.type == ChestData.Type.LEFT) ?: return null
        return runCatching { block.getRelative(face).takeIf { it.type == block.type } }.getOrNull()
    }

    private fun turn(face: BlockFace, clockwise: Boolean): BlockFace? = when (face) {
        BlockFace.NORTH -> if (clockwise) BlockFace.EAST else BlockFace.WEST
        BlockFace.EAST -> if (clockwise) BlockFace.SOUTH else BlockFace.NORTH
        BlockFace.SOUTH -> if (clockwise) BlockFace.WEST else BlockFace.EAST
        BlockFace.WEST -> if (clockwise) BlockFace.NORTH else BlockFace.SOUTH
        else -> null
    }
}
