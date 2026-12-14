package com.tracel.platform.paper.cartridges.item

import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Tag

/**
 * The cushions tag. Looked up by key: older servers have no cushions,
 * so there is nothing to link against.
 */
private val cushions: Tag<Material>? by lazy {
    Bukkit.getTag(Tag.REGISTRY_ITEMS, NamespacedKey.minecraft("cushions"), Material::class.java)
}

/**
 * Whether this is a spawn egg.
 */
internal fun Material.isSpawnEgg(): Boolean = name.endsWith("_SPAWN_EGG")

/**
 * Whether using this item puts an entity into the world: a spawn egg,
 * a cushion, a bucket of fish.
 */
internal fun Material.spawnsAnEntity(): Boolean = when {
    isSpawnEgg() || cushions?.isTagged(this) == true -> true
    !isBucket() -> false
    else -> this !in LifelessBucket.materials
}
