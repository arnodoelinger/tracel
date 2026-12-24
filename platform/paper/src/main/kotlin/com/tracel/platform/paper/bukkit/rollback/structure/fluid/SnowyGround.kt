package com.tracel.platform.paper.bukkit.rollback.structure.fluid

import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits.Trait
import com.tracel.platform.paper.bukkit.rollback.structure.block.paint
import com.tracel.platform.paper.cartridges.nature.isSnowId
import com.tracel.platform.paper.cartridges.nature.isSnowMaterial
import org.bukkit.World
import org.bukkit.block.data.Snowable

/**
 * Whether [shape] is a snow shape, using the cache.
 */
internal fun isSnowShape(shape: BlockShape): Boolean = Trait.SNOW in ShapeTraits.of(shape)

/**
 * Whether [shape] is a snow shape, without using the cache.
 */
internal fun snowShapeUncached(shape: BlockShape): Boolean {
    val data = BlockDataCache.of(shape.data)
    if (data != null) return isSnowMaterial(data.material)
    return isSnowId(shape.data.value.substringBefore('[').substringAfter(':'))
}

/**
 * Fix the snowy ground property of blocks after a rollback.
 */
internal suspend fun fixSnowyGround(
    world: World,
    steps: List<StructureStep.SetBlock>,
    owns: (Int, Int) -> Boolean,
    pace: suspend () -> Unit = {},
) {
    steps.eachBlock { _, x, y, z, target, expected ->
        pace()
        if (!isSnowShape(target) && !isSnowShape(expected)) return@eachBlock
        if (!owns(x, z)) return@eachBlock
        val below = world.getBlockAt(x, y - 1, z)
        val data = below.blockData
        if (data !is Snowable) return@eachBlock
        val shouldBeSnowy = isSnowMaterial(world.getBlockAt(x, y, z).type)
        if (data.isSnowy != shouldBeSnowy) {
            data.isSnowy = shouldBeSnowy
            below.paint(data)
        }
    }
}
