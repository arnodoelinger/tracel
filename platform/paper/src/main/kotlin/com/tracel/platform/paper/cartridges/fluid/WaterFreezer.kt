package com.tracel.platform.paper.cartridges.fluid

import com.tracel.platform.paper.bukkit.item.GameMaterial
import com.tracel.platform.paper.bukkit.item.materialNamed
import com.tracel.platform.paper.bukkit.item.materialsOf
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace

private val SIDES = listOf(
    BlockFace.NORTH,
    BlockFace.EAST,
    BlockFace.SOUTH,
    BlockFace.WEST
)

/**
 * Blocks that turn the water beside them into brittle ice.
 */
internal enum class WaterFreezer(override val material: Material?) : GameMaterial {
    BLUE_ICE(Material.BLUE_ICE.takeIf { materialNamed("brittle_ice") != null });

    companion {
        val materials: Set<Material> = materialsOf(entries)
    }
}

/**
 * Whether this material freezes the water beside it.
 */
internal fun Material.freezesWaterBeside(): Boolean = this in WaterFreezer.materials

/**
 * The water beside this cell, the cells a freezer here turns to ice.
 */
internal fun Block.waterBeside(): List<Block> = SIDES.map { getRelative(it) }.filter { it.type == Material.WATER }
