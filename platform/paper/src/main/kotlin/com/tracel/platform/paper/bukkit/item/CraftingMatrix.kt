package com.tracel.platform.paper.bukkit.item

import com.tracel.engine.model.item.ItemKey
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.ItemStack

/**
 * Reads `Inventory.contents`, including the result slot of a [CraftingInventory].
 */
fun Array<ItemStack?>.toItemTotals(): Map<ItemKey, Long> = asIterable().toItemTotals()

/**
 * Iterable of [ItemStack]s, including the result slot of a [CraftingInventory].
 */
fun Iterable<ItemStack?>.toItemTotals(): Map<ItemKey, Long> {
    val totals = mutableMapOf<ItemKey, Long>()
    for (stack in this) {
        if (stack == null || stack.type.isAir || stack.amount <= 0) continue
        stack.addTo(totals)
    }
    return totals
}
