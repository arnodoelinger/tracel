package com.tracel.plugin.bukkit.block

import com.tracel.annotations.Unstable
import com.tracel.plugin.bukkit.GameMaterial
import com.tracel.plugin.bukkit.materialNamed
import com.tracel.plugin.bukkit.materialsOf
import org.bukkit.Material

/**
 * What water and lava leave behind where they meet, freeze or cool.
 */
@Unstable
internal enum class FluidMadeBlock(override val material: Material?) : GameMaterial {
    COBBLESTONE(Material.COBBLESTONE),
    STONE(Material.STONE),
    OBSIDIAN(Material.OBSIDIAN),
    BASALT(Material.BASALT),
    ICE(Material.ICE),
    FROSTED_ICE(Material.FROSTED_ICE),
    BRITTLE_ICE(materialNamed("brittle_ice"));

    companion {
        val materials: Set<Material> = materialsOf(entries)
    }
}
