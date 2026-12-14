package com.tracel.platform.paper.bukkit.names

import org.bukkit.Material

internal val VANILLA_ITEM_NAMES: List<String> by lazy { vanillaNames(items = true, blocks = false) }

internal val VANILLA_BLOCK_NAMES: List<String> by lazy { vanillaNames(items = false, blocks = true) }

private fun vanillaNames(items: Boolean, blocks: Boolean): List<String> =
    Material.entries
        .asSequence()
        .filter { !it.isLegacy }
        .filter { (items && it.isItem) || (blocks && it.isBlock) }
        .map { it.name.lowercase() }
        .toList()
