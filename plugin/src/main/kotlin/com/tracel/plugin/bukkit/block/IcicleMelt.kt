package com.tracel.plugin.bukkit.block

import com.tracel.annotations.Unstable
import com.tracel.plugin.bukkit.materialNamed
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace

private val ICICLE: Material? = materialNamed("icicle")

private const val MELT_LIGHT = 4

/**
 * Whether the icicle here is melting: too much block light, magma one or two below, or the nether.
 * Nobody did it, however recently somebody walked past.
 */
@Unstable
internal fun Block.isMeltingIcicle(): Boolean {
    if (ICICLE == null || type != ICICLE) return false
    if (world.environment == World.Environment.NETHER) return true
    if (lightFromBlocks > MELT_LIGHT) return true
    val below = getRelative(BlockFace.DOWN)
    return below.type == Material.MAGMA_BLOCK || below.getRelative(BlockFace.DOWN).type == Material.MAGMA_BLOCK
}
