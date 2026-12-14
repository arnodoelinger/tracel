package com.tracel.platform.paper.cartridges.item

import com.tracel.platform.paper.bukkit.item.GameMaterial
import com.tracel.platform.paper.bukkit.item.materialsOf
import org.bukkit.Material

/**
 * Buckets with nothing alive in them. Every other filled bucket puts a mob
 * into the world.
 */
internal enum class LifelessBucket(override val material: Material?) : GameMaterial {
    WATER_BUCKET(Material.WATER_BUCKET),
    LAVA_BUCKET(Material.LAVA_BUCKET),
    MILK_BUCKET(Material.MILK_BUCKET),
    POWDER_SNOW_BUCKET(Material.POWDER_SNOW_BUCKET),

    ;

    companion {
        val materials: Set<Material> = materialsOf(entries)
    }
}

/**
 * Whether this is a bucket, empty or full.
 */
internal fun Material.isBucket(): Boolean = this == Material.BUCKET || name.endsWith("_BUCKET")
