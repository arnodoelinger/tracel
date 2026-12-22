package com.tracel.platform.paper.cartridges.mechanics

import org.bukkit.Material
import org.bukkit.Tag

/**
 * Whether this block goes together with what held it.
 */
internal fun Material.leavesSilently(): Boolean = Tag.RAILS.isTagged(this) || Tag.BEDS.isTagged(this)
