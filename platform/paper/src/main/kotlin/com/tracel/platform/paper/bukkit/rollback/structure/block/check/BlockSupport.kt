package com.tracel.platform.paper.bukkit.rollback.structure.block.check

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.rollback.structure.block.blockAt
import com.tracel.platform.paper.cartridges.common.AIR
import com.tracel.platform.paper.cartridges.hazard.isFireBlock
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block

/**
 * Solid and not falling; safe to place in any order, needs nothing under or around it first.
 */
internal fun BlockShape.standsAlone(): Boolean = ShapeTraits.Trait.STANDS_ALONE in ShapeTraits.of(this)

/**
 * Falls without support (sand, gravel, concrete powder, ...) — must go down after its support.
 */
internal fun BlockShape.hasGravity(): Boolean = ShapeTraits.Trait.GRAVITY in ShapeTraits.of(this)

/**
 * Would pop off, drop and all, the first time physics looks at it.
 */
internal fun BlockShape.unsupportedAt(block: Block): Boolean {
    if (standsAlone() || hasGravity() || isAir()) return false
    val data = BlockDataCache.of(data) ?: return false
    if (data.material == Material.BIG_DRIPLEAF_STEM) return false
    return runCatching { !data.isSupported(block) }.getOrDefault(false)
}

/**
 * [unsupportedAt] for the block at [at], opened only when the answer depends on it.
 */
internal fun BlockShape.unsupportedAt(world: World, at: BlockPos): Boolean {
    return !(standsAlone() || hasGravity() || isAir()) && unsupportedAt(world.blockAt(at))
}

/**
 * Whether it's a fire.
 */
internal fun BlockShape.isFire(): Boolean = ShapeTraits.Trait.FIRE in ShapeTraits.of(this)

/**
 * Whether it's an air.
 */
internal fun BlockShape.isAir(): Boolean =
    this == AIR || ShapeTraits.Trait.AIR in ShapeTraits.of(this)

/**
 * Same check as [BlockShape.isFire], against the block actually in the world.
 */
internal fun Block.isFire(): Boolean =
    type.isFireBlock()
