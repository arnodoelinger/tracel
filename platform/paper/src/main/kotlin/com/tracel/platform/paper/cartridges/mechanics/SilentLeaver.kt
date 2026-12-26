package com.tracel.platform.paper.cartridges.mechanics

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.util.geometry.structuralPartnerOf
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.World

/**
 * Whether nothing [at] this place would hold this block now.
 */
internal fun BlockShape.fallsOff(world: World, at: BlockPos): Boolean =
    BlockDataCache.of(data)?.isSupported(Location(world, at.x.toDouble(), at.y.toDouble(), at.z.toDouble())) == false

/**
 * Whether this block, once [at] this place, went together with what held it or with its other half.
 */
internal fun BlockShape.leavesWithOthers(at: BlockPos): Boolean =
    structuralPartnerOf(at, this) != null || Bukkit.getWorld(at.world.uuid)?.let { fallsOff(it, at) } == true
