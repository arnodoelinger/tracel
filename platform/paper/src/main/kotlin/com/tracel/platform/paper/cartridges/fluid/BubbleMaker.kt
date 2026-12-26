package com.tracel.platform.paper.cartridges.fluid

import org.bukkit.Material
import org.bukkit.Tag

/**
 * Whether the bubbles this material makes of the water above pull down, or `null` if it makes none.
 */
internal fun Material.bubbleDrag(): Boolean? = when {
    Tag.ENABLES_BUBBLE_COLUMN_DRAG_DOWN.isTagged(this) -> true
    Tag.ENABLES_BUBBLE_COLUMN_PUSH_UP.isTagged(this) -> false
    else -> null
}

/**
 * Whether this material makes a bubble column out of the water above it.
 */
internal fun Material.makesBubbles(): Boolean = bubbleDrag() != null
