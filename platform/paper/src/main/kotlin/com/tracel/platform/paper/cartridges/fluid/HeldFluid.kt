package com.tracel.platform.paper.cartridges.fluid

import com.tracel.platform.common.capture.blame.Fluid
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.data.Waterlogged

internal fun Block.holdsFreeFluid(): Boolean = fluidOf(this) != null

/**
 * What flows in [block]: it may be the fluid itself, be waterlogged, or live under water like kelp.
 */
internal fun fluidOf(block: Block): Fluid? {
    val type = block.world.getFluidData(block.x, block.y, block.z).fluidType
    return when {
        Tag.FLUIDS_WATER.isTagged(type) -> Fluid.WATER
        Tag.FLUIDS_LAVA.isTagged(type) -> Fluid.LAVA
        else -> null
    }
}

/**
 * Whether this only lives under water and is water itself, like kelp.
 */
internal fun Block.isWaterPlant(): Boolean =
    fluidOf(this) == Fluid.WATER && !type.isFluidBlock() && blockData !is Waterlogged
