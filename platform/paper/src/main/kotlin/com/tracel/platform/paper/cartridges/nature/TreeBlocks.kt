package com.tracel.platform.paper.cartridges.nature

import org.bukkit.Material
import org.bukkit.Tag

private val GROWN_ON_TREES = setOf(
    Material.VINE,
    Material.COCOA,
    Material.BEE_NEST,
    Material.MANGROVE_ROOTS,
    Material.PALE_HANGING_MOSS,
    Material.CREAKING_HEART,
    Material.SHROOMLIGHT,
)
private val HUGE_MUSHROOM = setOf(Material.MUSHROOM_STEM, Material.RED_MUSHROOM_BLOCK, Material.BROWN_MUSHROOM_BLOCK)

/**
 * Whether this material is a log leaves count their distance from.
 */
internal fun Material.isLog(): Boolean = Tag.LOGS.isTagged(this)

internal fun Material.isHugeMushroom(): Boolean = this in HUGE_MUSHROOM

/**
 * Whether this material comes with a tree or a huge mushroom when a world is generated.
 */
internal fun Material.growsWithTrees(): Boolean =
    Tag.COMPLETES_FIND_TREE_TUTORIAL.isTagged(this) || isHugeMushroom() || this in GROWN_ON_TREES
