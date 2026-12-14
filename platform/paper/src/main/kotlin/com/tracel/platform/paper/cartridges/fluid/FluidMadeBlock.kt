package com.tracel.platform.paper.cartridges.fluid

import com.tracel.platform.paper.bukkit.item.GameMaterial
import com.tracel.platform.paper.bukkit.item.materialNamed
import com.tracel.platform.paper.bukkit.item.materialsOf
import org.bukkit.Material

/**
 * What water and lava leave behind where they meet, freeze or cool.
 */
internal enum class FluidMadeBlock(override val material: Material?) : GameMaterial {
    COBBLESTONE(Material.COBBLESTONE),
    STONE(Material.STONE),
    OBSIDIAN(Material.OBSIDIAN),
    BASALT(Material.BASALT),
    ICE(Material.ICE),
    FROSTED_ICE(Material.FROSTED_ICE),
    BRITTLE_ICE(materialNamed("brittle_ice")),

    ;

    companion {
        val materials: Set<Material> = materialsOf(entries)
    }
}
