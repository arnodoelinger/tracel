package com.tracel.platform.paper.bukkit.names

import org.bukkit.Material
import org.bukkit.entity.EntityType

internal val VANILLA_ITEM_NAMES: List<String> by lazy { vanillaNames(items = true, blocks = false) }

internal val VANILLA_BLOCK_NAMES: List<String> by lazy { vanillaNames(items = false, blocks = true) }

internal val VANILLA_ENTITY_NAMES: List<String> by lazy {
    EntityType.entries.filter { it != EntityType.UNKNOWN }.map { it.name.lowercase() }
}

private fun vanillaNames(items: Boolean, blocks: Boolean): List<String> =
    Material.entries
        .asSequence()
        .filter { !it.isLegacy }
        .filter { (items && it.isItem) || (blocks && it.isBlock) }
        .map { it.name.lowercase() }
        .toList()
