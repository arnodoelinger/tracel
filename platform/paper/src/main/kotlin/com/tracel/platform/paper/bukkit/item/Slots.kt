package com.tracel.platform.paper.bukkit.item

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.inventory.EntityEquipment
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack

/**
 * Writes one slot, empties it by default. A slot the server refuses does not stop the rest.
 */
internal fun Inventory.put(slot: Int, stack: ItemStack = ItemStack.empty()) {
    runCatching { setItem(slot, stack) }.orLog(Tried.ITEMS, slot)
}

internal fun EntityEquipment.put(slot: EquipmentSlot, stack: ItemStack = ItemStack.empty()) {
    runCatching { setItem(slot, stack) }.orLog(Tried.ITEMS, slot)
}
