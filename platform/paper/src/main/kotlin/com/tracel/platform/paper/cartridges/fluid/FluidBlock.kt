package com.tracel.platform.paper.cartridges.fluid

import org.bukkit.Material

/**
 * Whether this material is nothing but fluid: water, lava, a bubble column.
 */
internal fun Material.isFluidBlock(): Boolean =
    this == Material.WATER || this == Material.LAVA || this == Material.BUBBLE_COLUMN
