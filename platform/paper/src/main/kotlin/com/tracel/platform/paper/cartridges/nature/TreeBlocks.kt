package com.tracel.platform.paper.cartridges.nature

import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Leaves

private val GROWN_ON_TREES = setOf(
    Material.VINE,
    Material.COCOA,
    Material.BEE_NEST,
    Material.MANGROVE_ROOTS,
    Material.PALE_HANGING_MOSS,
    Material.CREAKING_HEART,
    Material.SHROOMLIGHT,
    Material.MUSHROOM_STEM,
    Material.RED_MUSHROOM_BLOCK,
    Material.BROWN_MUSHROOM_BLOCK,
)

internal const val LEAF_MAX_DISTANCE: Int = 7

/**
 * Whether this material is a log leaves count their distance from.
 */
internal fun Material.isLog(): Boolean = Tag.LOGS.isTagged(this)

/**
 * Whether [data] is part of a tree: a log or leaves.
 */
internal fun isTreePart(data: BlockData): Boolean = data.material.isLog() || data is Leaves

/**
 * Whether this material comes with a tree or a huge mushroom when a world is generated.
 */
internal fun Material.growsWithTrees(): Boolean =
    isLog() || Tag.LEAVES.isTagged(this) || Tag.WART_BLOCKS.isTagged(this) || this in GROWN_ON_TREES
