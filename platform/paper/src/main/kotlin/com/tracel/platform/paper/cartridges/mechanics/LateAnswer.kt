package com.tracel.platform.paper.cartridges.mechanics

import com.tracel.platform.paper.bukkit.item.GameMaterial
import com.tracel.platform.paper.bukkit.item.materialNamed
import com.tracel.platform.paper.bukkit.item.materialsOf
import org.bukkit.Material
import org.bukkit.block.Block

/**
 * Blocks that don't give way in the tick their support goes: the game schedules
 * their break one tick later.
 *
 * Everything that just pops off, a torch or a sign, goes in the same tick;
 * whatever falls waits two.
 */
internal enum class LateAnswer(override val material: Material?) : GameMaterial {
    SUGAR_CANE(Material.SUGAR_CANE),
    CACTUS(Material.CACTUS),
    BAMBOO(Material.BAMBOO),
    CHORUS_PLANT(Material.CHORUS_PLANT),
    CHORUS_FLOWER(Material.CHORUS_FLOWER),
    SCAFFOLDING(Material.SCAFFOLDING),
    KELP(Material.KELP),
    KELP_PLANT(Material.KELP_PLANT),
    TWISTING_VINES(Material.TWISTING_VINES),
    TWISTING_VINES_PLANT(Material.TWISTING_VINES_PLANT),
    WEEPING_VINES(Material.WEEPING_VINES),
    WEEPING_VINES_PLANT(Material.WEEPING_VINES_PLANT),
    CAVE_VINES(Material.CAVE_VINES),
    CAVE_VINES_PLANT(Material.CAVE_VINES_PLANT),
    PALE_HANGING_MOSS(Material.PALE_HANGING_MOSS),
    BIG_DRIPLEAF_STEM(Material.BIG_DRIPLEAF_STEM),

    ;

    companion {
        val materials: Set<Material> = materialsOf(entries)
        val speleothems: Set<Material> = setOfNotNull(Material.POINTED_DRIPSTONE, materialNamed("icicle"))

        const val SAME_TICK = 0
        const val SCHEDULED = 1
        const val FALLING = 2
    }
}

/**
 * How many ticks after a change beside it the game makes this block answer;
 * 0 is the same tick.
 */
internal fun Block.answerDelay(): Int {
    val type = type
    return when {
        type in LateAnswer.speleothems ->
            if ("vertical_direction=down" in blockData.asString) LateAnswer.FALLING else LateAnswer.SCHEDULED
        type in LateAnswer.materials -> LateAnswer.SCHEDULED
        type.hasGravity() -> LateAnswer.FALLING
        else -> LateAnswer.SAME_TICK
    }
}
