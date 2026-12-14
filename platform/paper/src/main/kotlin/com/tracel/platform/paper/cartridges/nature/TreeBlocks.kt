package com.tracel.platform.paper.cartridges.nature

import com.tracel.api.Unstable
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Leaves

@Unstable
internal const val LEAF_MAX_DISTANCE: Int = 7

/**
 * Whether this material is a log leaves count their distance from.
 */
internal fun Material.isLog(): Boolean = Tag.LOGS.isTagged(this)

/**
 * Whether [data] is part of a tree: a log or leaves.
 */
internal fun isTreePart(data: BlockData): Boolean = data.material.isLog() || data is Leaves
