package com.tracel.platform.paper.cartridges.hazard

import com.tracel.platform.paper.bukkit.item.GameMaterial
import com.tracel.platform.paper.bukkit.item.materialsOf
import org.bukkit.Material

/**
 * Fire of any kind.
 */
internal enum class FireBlock(override val material: Material?) : GameMaterial {
    FIRE(Material.FIRE),
    SOUL_FIRE(Material.SOUL_FIRE),

    ;

    companion {
        val materials: Set<Material> = materialsOf(entries)
    }
}

/**
 * Whether this material is fire.
 */
internal fun Material.isFireBlock(): Boolean = this in FireBlock.materials
