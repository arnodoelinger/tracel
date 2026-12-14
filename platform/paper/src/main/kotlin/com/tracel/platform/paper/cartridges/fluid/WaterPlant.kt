package com.tracel.platform.paper.cartridges.fluid

import com.tracel.platform.paper.bukkit.item.GameMaterial
import com.tracel.platform.paper.bukkit.item.materialsOf
import org.bukkit.Material

/**
 * Plants that only exist under water and are water themselves:
 * no `waterlogged` property, always wet.
 */
internal enum class WaterPlant(override val material: Material?) : GameMaterial {
    KELP(Material.KELP),
    KELP_PLANT(Material.KELP_PLANT),
    SEAGRASS(Material.SEAGRASS),
    TALL_SEAGRASS(Material.TALL_SEAGRASS),

    ;

    companion {
        val materials: Set<Material> = materialsOf(entries)
    }
}
