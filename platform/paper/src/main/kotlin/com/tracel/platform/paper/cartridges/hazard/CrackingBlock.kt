package com.tracel.platform.paper.cartridges.hazard

import com.tracel.platform.paper.bukkit.item.GameMaterial
import com.tracel.platform.paper.bukkit.item.materialNamed
import com.tracel.platform.paper.bukkit.item.materialsOf
import org.bukkit.Material

/**
 * Blocks that crack under whoever stands on them and break when the last crack goes,
 * taking the cracks of their neighbors one stage further.
 *
 * The first crack is the walker's own event; the later ones and the break are the
 * world's, with no walker named.
 */
internal enum class CrackingBlock(override val material: Material?) : GameMaterial {
    BRITTLE_ICE(materialNamed("brittle_ice")),

    ;

    companion {
        val materials: Set<Material> = materialsOf(entries)
    }
}

/**
 * Whether this material cracks underfoot.
 */
internal fun Material.cracksUnderfoot(): Boolean = this in CrackingBlock.materials
