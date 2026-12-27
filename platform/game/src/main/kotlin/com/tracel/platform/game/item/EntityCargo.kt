package com.tracel.platform.game.item

import com.tracel.platform.game.entity.wasGiven
import com.tracel.platform.game.packed
import net.minecraft.world.Container
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse
import net.minecraft.world.entity.animal.equine.AbstractHorse
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.npc.InventoryCarrier
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.*

/**
 * The inventory of this entity, without what it wears. `null` if it has none.
 */
public fun Entity.carriedSlots(): Cargo? = when (this) {
    is ContainerEntity -> (this as Container).cargo()
    is AbstractHorse -> {
        val worn = worn(listOf(EquipmentSlot.SADDLE, EquipmentSlot.BODY))
        val inside = packed
        Cargo(
            size = worn.size + inside.containerSize,
            read = { if (it < worn.size) worn[it] else inside.getItem(it - worn.size) },
            write = { slot, stack -> if (slot < worn.size) worn[slot] = stack else inside.setItem(slot - worn.size, stack) },
        )
    }
    is InventoryCarrier -> inventory.cargo()
    else -> null
}

/**
 * Everything the ledger keeps for this entity.
 */
public val Entity.cargo: List<ItemStack>
    get() = surfaces().flatMap { it.stacks() } + strappedChest()

/**
 * Whether this can carry anything at all.
 */
public val Entity.canCarry: Boolean get() = this is Mob || this is ArmorStand || this is ItemFrame || this is ContainerEntity

/**
 * Takes everything off this entity.
 */
public fun Entity.takeCargo(by: Player? = null): List<ItemStack> {
    if (this is ContainerEntity) unpackChestVehicleLootTable(by)
    val chest = strappedChest()
    val taken = surfaces().flatMap { it.takeAll() }
    if (chest.isNotEmpty()) (this as AbstractChestedHorse).setChest(false)
    return taken + chest
}

/**
 * Leaves nothing on this entity, not even loot to be rolled.
 */
public fun Entity.strip() {
    if (this is ContainerEntity) containerLootTable = null
    val _ = takeCargo()
}

private fun Entity.surfaces(): List<Cargo> = listOfNotNull(
    carriedSlots(),
    when (this) {
        is ItemFrame -> Cargo(1, { item }) { _, stack -> setItem(stack, false) }
        is ArmorStand -> worn(EquipmentSlot.entries)
        is AbstractHorse -> null
        is Mob -> worn(EquipmentSlot.entries.filter(::wasGiven))
        else -> null
    },
)

private fun LivingEntity.worn(slots: List<EquipmentSlot>) =
    Cargo(slots.size, { getItemBySlot(slots[it]) }) { slot, stack -> setItemSlot(slots[slot], stack) }

private fun Entity.strappedChest(): List<ItemStack> =
    if (this is AbstractChestedHorse && hasChest()) listOf(ItemStack(Items.CHEST)) else emptyList()
