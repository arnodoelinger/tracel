package com.tracel.platform.paper.bukkit.rollback.structure.block.check

import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.cartridges.fluid.FluidMadeBlock
import com.tracel.platform.paper.cartridges.fluid.poursLikeFluid
import com.tracel.platform.paper.cartridges.nature.NaturalBlock
import com.tracel.platform.paper.cartridges.nature.SoilBlock
import com.tracel.platform.paper.cartridges.nature.Weathering
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Ageable
import org.bukkit.block.data.Waterlogged

// TODO: rewrite

/**
 * Whether what stands here is the world moving on from [expected] by itself (fluid, fire, gravity,
 * growth, weathering, a state flip) rather than somebody's later build.
 */
internal fun Block.drifted(expected: BlockShape): Boolean {
    val data = blockData
    return drifted(
        type,
        isLiquid,
        runCatching { isReplaceable }.getOrDefault(false),
        data is Ageable,
        data is Waterlogged && data.isWaterlogged,
        expected,
        besideFluid = type !in FluidMadeBlock.materials || touchesLiquid(),
    )
}

/**
 * World moved on from [expected] by itself: fluid, fire, gravity, growth,
 * weathering, a state flip.
 */
internal fun drifted(
    type: Material,
    liquid: Boolean,
    replaceable: Boolean,
    ageable: Boolean,
    waterlogged: Boolean,
    expected: BlockShape,
    besideFluid: Boolean = true,
): Boolean {
    if (type.isAir || liquid || type.hasGravity() || type in NaturalBlock.materials) return true
    if (replaceable) return true
    val was = BlockDataCache.of(expected.data)?.material ?: return false
    if (type == was) return true
    if (ageable || waterlogged && was.isAir) return true
    if (was.poursLikeFluid() || was.isAir) return type in FluidMadeBlock.materials && besideFluid
    if (type in SoilBlock.materials && was in SoilBlock.materials) return true
    return Weathering.sameCore(type, was)
}

private fun Block.touchesLiquid(): Boolean =
    FACES.any { runCatching { getRelative(it).isLiquid }.getOrDefault(false) }

private val FACES = listOf(
    BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST,
)
