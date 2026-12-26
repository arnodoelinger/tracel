package com.tracel.platform.paper.cartridges.nature

import org.bukkit.Material
import org.bukkit.Tag

/**
 * Whether [material] is snow, which turns the ground under it snowy.
 */
internal fun isSnowMaterial(material: Material): Boolean = Tag.SNOW.isTagged(material)
