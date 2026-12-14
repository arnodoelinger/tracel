package com.tracel.platform.paper.cartridges.entity

import com.tracel.platform.paper.bukkit.item.put
import com.tracel.platform.paper.bukkit.ledger.entity.CargoSurface
import com.tracel.platform.paper.bukkit.ledger.entity.addIfPresent
import org.bukkit.entity.*
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Entity
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack

/**
 * What a mob picked up or was handed.
 */
internal object MobEquipmentCargo : CargoSurface {
    override infix fun matches(entity: Entity): Boolean = entity is Mob && entity !is ArmorStand && entity !is AbstractHorse

    fun owned(mob: Mob): List<EquipmentSlot> {
        val equipment = mob.equipment
        return EquipmentSlot.entries.filter { slot ->
            runCatching {
                mob.canUseEquipmentSlot(slot) &&
                        (equipment.getDropChance(slot) >= 1f || mob is CopperGolem && slot == EquipmentSlot.HAND)
            }.getOrDefault(false)
        }
    }

    override fun collect(entity: Entity, add: (ItemStack?) -> Unit) {
        val mob = entity as Mob
        for (slot in owned(mob)) addIfPresent(runCatching { mob.equipment.getItem(slot) }.getOrNull(), add)
    }

    override fun empty(entity: Entity) {
        val mob = entity as Mob
        for (slot in owned(mob)) mob.equipment.put(slot)
    }

    override fun save(entity: Entity): Any {
        val mob = entity as Mob
        return owned(mob).associateWith { mob.equipment.getItem(it).clone() }
    }

    override fun restore(entity: Entity, saved: Any?) {
        @Suppress("UNCHECKED_CAST")
        val slots = saved as? Map<EquipmentSlot, ItemStack> ?: return
        val mob = entity as Mob
        for ([slot, stack] in slots) mob.equipment.put(slot, stack)
    }
}
