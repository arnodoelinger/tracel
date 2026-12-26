package com.tracel.platform.paper.bukkit.item

import org.bukkit.Material
import org.bukkit.Tag

/**
 * Whether using this item on a creeper sets it off.
 */
internal fun Material.ignitesCreepers(): Boolean = Tag.ITEMS_CREEPER_IGNITERS.isTagged(this)
