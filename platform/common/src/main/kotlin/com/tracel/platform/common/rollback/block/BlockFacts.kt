package com.tracel.platform.common.rollback.block

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.rollback.world.LiveWorld

// The game keeps these in its code, no tag or property tells them from other stone
private val HARDENED = setOf("minecraft:cobblestone", "minecraft:stone", "minecraft:obsidian", "minecraft:basalt")
private val WEATHERED = Regex("^(minecraft:)(waxed_)?(exposed_|weathered_|oxidized_)?")

private const val DRIPLEAF_STEM = "minecraft:big_dripleaf_stem" // Its own rules let it stand only under a leaf


internal val BlockShape.isAir: Boolean get() = this == AIR || BlockTrait.AIR in traits
internal val BlockShape.isFire: Boolean get() = BlockTrait.FIRE in traits
internal val BlockShape.falls: Boolean get() = BlockTrait.FALLS in traits

/**
 * Solid and not falling; safe to place in any order, needs nothing under or around it first.
 */
internal val BlockShape.standsAlone: Boolean
    get() = traits.let { BlockTrait.UNKNOWN in it || BlockTrait.SOLID in it && BlockTrait.FALLS !in it }

/**
 * Whether water or lava can be in it.
 */
internal val Set<BlockTrait>.isWet: Boolean
    get() = BlockTrait.UNKNOWN in this || BlockTrait.WATERED in this || isFluid

/**
 * Nothing but fluid: water, lava, a bubble column.
 */
internal val Set<BlockTrait>.isFluid: Boolean
    get() = BlockTrait.WATER in this || BlockTrait.LAVA in this || BlockTrait.BUBBLES in this

internal val Set<BlockTrait>.makesBubbles: Boolean get() = BlockTrait.PUSHES_BUBBLES in this || BlockTrait.PULLS_BUBBLES in this

/**
 * Whether it would pop off, drop and all, the first time the game looks at it.
 */
internal fun BlockShape.unsupportedAt(world: LiveWorld, at: BlockPos): Boolean {
    if (standsAlone || falls || isAir || data.value.blockName == DRIPLEAF_STEM) return false
    return runCatching { !world.blockAt(at).bears(data.value) }.getOrDefault(false)
}

internal fun LiveWorld.blockAt(at: BlockPos): LiveBlock = blockAt(at.x, at.y, at.z)

/**
 * Whether fire alone tells [live] from [expected]. It comes and goes by itself,
 * so nobody built over anything.
 */
internal fun onlyBurned(live: Set<BlockTrait>, expected: Set<BlockTrait>): Boolean =
    BlockTrait.FIRE in live || BlockTrait.AIR in live && BlockTrait.FIRE in expected

/**
 * Whether [live] standing where [expected] was is the world moving on by itself
 * (fluid, fire, gravity, growth, weathering, a state flip) rather than somebody's
 * later build.
 */
internal fun drifted(live: String, expected: BlockShape, besideFluid: () -> Boolean): Boolean {
    val now = traitsOf(live)
    if (MOVES_ON.any { it in now } || now.isFluid) return true
    val was = expected.traits
    if (BlockTrait.UNKNOWN in was) return false
    val name = live.blockName
    val before = expected.data.value.blockName
    return when {
        name == before -> true
        BlockTrait.WATERLOGGED in now && BlockTrait.AIR in was -> true
        BlockTrait.AIR in was || BlockTrait.WATER in was || BlockTrait.LAVA in was -> name in HARDENED && besideFluid()
        BlockTrait.SOIL in now && BlockTrait.SOIL in was -> true
        else -> WEATHERED.replace(name, "$1") == WEATHERED.replace(before, "$1")
    }
}

private val MOVES_ON = listOf(BlockTrait.AIR, BlockTrait.FALLS, BlockTrait.GROWS, BlockTrait.REPLACEABLE, BlockTrait.FIRE)
