package com.tracel.platform.paper.cartridges.fluid

import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import org.bukkit.block.data.BlockData

/**
 * Water, lava, bubble column, etc.
 */
internal fun isFluid(data: BlockData): Boolean = data.material.isFluidBlock()

/**
 * Whether it has fluid shape.
 */
internal fun isFluidShape(shape: BlockShape): Boolean {
    val data = BlockDataCache.of(shape.data)
    if (data != null) return isFluid(data)
    return isFluidId(shape.data.value.substringBefore('[').substringAfter(':'))
}
