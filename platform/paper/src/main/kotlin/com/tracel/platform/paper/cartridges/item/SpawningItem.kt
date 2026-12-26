package com.tracel.platform.paper.cartridges.item

import com.tracel.platform.common.server.classes.ServerClass
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Tag

private val itemOf by lazy { ServerClass.CRAFT_NUMBERS.load().getMethod("getItem", Material::class.java) }

/**
 * The cushions tag. Looked up by key: older servers have no cushions,
 * so there is nothing to link against.
 */
private val cushions: Tag<Material>? by lazy {
    Bukkit.getTag(Tag.REGISTRY_ITEMS, NamespacedKey.minecraft("cushions"), Material::class.java)
}

/**
 * Whether using this item puts an entity into the world: a spawn egg,
 * a cushion, a bucket of fish.
 */
internal fun Material.spawnsAnEntity(): Boolean =
    isA(ServerClass.SPAWN_EGG_ITEM) || isA(ServerClass.MOB_BUCKET_ITEM) || cushions?.isTagged(this) == true

/**
 * Whether this is a bucket, empty or full.
 */
internal fun Material.isBucket(): Boolean = isA(ServerClass.POURING_ITEM)

private fun Material.isA(kind: ServerClass): Boolean = kind.load().isInstance(itemOf(null, this))
