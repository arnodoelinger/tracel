package com.tracel.platform.paper.listener.support

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace

private val BRITTLE_ICE = Material.matchMaterial("brittle_ice")
private val SIDES = listOf(
    BlockFace.NORTH,
    BlockFace.EAST,
    BlockFace.SOUTH,
    BlockFace.WEST
)

/**
 * Whether this material turns the water beside it into brittle ice. Older versions have none.
 */
internal fun Material.freezesWaterBeside(): Boolean = this == Material.BLUE_ICE && BRITTLE_ICE != null

/**
 * The water beside this cell, the cells a freezer here turns to ice.
 */
internal fun Block.waterBeside(): List<Block> = SIDES.map { getRelative(it) }.filter { it.type == Material.WATER }
