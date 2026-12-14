package com.tracel.platform.paper.bukkit.ledger

import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack

/**
 * Inventory slots.
 */
internal class InventorySlots(private val inventory: Inventory) : CargoSlots {
    override val size: Int get() = inventory.size
    override fun get(slot: Int): ItemStack? = inventory.getItem(slot)
    override fun set(slot: Int, stack: ItemStack?) = inventory.setItem(slot, stack)
}
