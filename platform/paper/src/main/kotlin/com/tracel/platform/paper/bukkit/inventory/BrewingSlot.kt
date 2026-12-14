package com.tracel.platform.paper.bukkit.inventory

import com.tracel.api.Unstable
import com.tracel.platform.paper.bukkit.item.GameMaterial
import com.tracel.platform.paper.bukkit.item.materialsOf
import org.bukkit.Material

@Unstable
internal val BREWING_FUEL: Material = Material.BLAZE_POWDER

@Unstable
internal const val BREWING_FUEL_CHARGES: Int = 20

/**
 * Where things go in a brewing stand.
 */
internal enum class BrewingSlot(val slots: List<Int>) {
    BOTTLES(listOf(0, 1, 2)),
    INGREDIENT(listOf(3)),
    FUEL(listOf(4)),

    ;

    companion {
        fun of(material: Material): BrewingSlot = when {
            material == BREWING_FUEL -> FUEL
            material in BrewingBottle.materials -> BOTTLES
            else -> INGREDIENT
        }
    }
}

/**
 * What a brewing stand's bottle slots take.
 */
internal enum class BrewingBottle(override val material: Material?) : GameMaterial {
    POTION(Material.POTION),
    SPLASH_POTION(Material.SPLASH_POTION),
    LINGERING_POTION(Material.LINGERING_POTION),
    GLASS_BOTTLE(Material.GLASS_BOTTLE),

    ;

    companion {
        val materials: Set<Material> = materialsOf(entries)
    }
}
