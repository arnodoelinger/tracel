package com.tracel.platform.paper.cartridges.hazard

import org.bukkit.GameRules
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace

/**
 * Whether this material is fire.
 */
internal fun Material.isFireBlock(): Boolean = Tag.FIRE.isTagged(this)

/**
 * Whether no fire in this world ever spreads or burns out.
 */
internal fun World.keepsFire(): Boolean = getGameRuleValue(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER) == 0

/**
 * Whether a fire here burns forever, because of what lies under it.
 */
internal fun Block.keepsFire(): Boolean {
    val under = getRelative(BlockFace.DOWN).type
    val endless = when (world.environment) {
        World.Environment.NETHER -> Tag.INFINIBURN_NETHER
        World.Environment.THE_END -> Tag.INFINIBURN_END
        else -> Tag.INFINIBURN_OVERWORLD
    }
    return endless.isTagged(under) || Tag.SOUL_FIRE_BASE_BLOCKS.isTagged(under)
}
