package com.tracel.platform.common.rollback.block

import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.server.game
import java.util.concurrent.ConcurrentHashMap

public val BlockShape.traits: Set<BlockTrait> get() = traitsOf(data.value)
public val LiveBlock.traits: Set<BlockTrait> get() = traitsOf(data)

private val known = ConcurrentHashMap<String, Set<BlockTrait>>()

/**
 * What a block state is to a restore.
 */
public enum class BlockTrait {
    UNKNOWN, // This version of the game has no such block
    AIR,
    SOLID,
    FALLS,
    REPLACEABLE,
    WATER,
    LAVA,
    BUBBLES,
    WATERED, // Has water in it, or can have
    WATERLOGGED,
    FLOWING,
    PUSHES_BUBBLES,
    PULLS_BUBBLES,
    FIRE,
    SNOW,
    LOG,
    LEAVES,
    TREE, // Comes with a tree or a huge mushroom when a world is made
    MUSHROOM, // Of a huge one
    EARTH, // Dirt and what it turns into under a tree
    YIELDS, // To a tree that grows
    GROWS, // Comes, goes and spreads by itself
    SOIL, // Turns into other ground by itself
    HOLDS_ITEMS,
    PUSHED, // On its way with a piston
}

/**
 * What [data] is. The game is asked once.
 */
public fun traitsOf(data: String): Set<BlockTrait> =
    known[data] ?: known.getOrPut(data) { game.blockTraits(data) ?: setOf(BlockTrait.UNKNOWN) }
