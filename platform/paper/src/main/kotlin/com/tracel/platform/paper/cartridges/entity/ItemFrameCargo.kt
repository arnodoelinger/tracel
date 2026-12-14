package com.tracel.platform.paper.cartridges.entity

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.ledger.entity.CargoSurface
import com.tracel.platform.paper.bukkit.ledger.entity.addIfPresent
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemFrame
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin

/**
 * The item shown in an item frame.
 *
 * @see ItemFrame
 */
internal object ItemFrameCargo : CargoSurface {
    override infix fun matches(entity: Entity): Boolean = entity is ItemFrame

    override fun collect(entity: Entity, add: (ItemStack?) -> Unit) {
        addIfPresent((entity as ItemFrame).item, add)
    }

    override fun empty(entity: Entity) {
        runCatching { (entity as ItemFrame).setItem(ItemStack.empty(), false) }.orLog(Tried.ITEMS)
    }

    override fun save(entity: Entity): Any = (entity as ItemFrame).item.clone()

    override fun restore(entity: Entity, saved: Any?) {
        val item = saved as? ItemStack ?: return
        (entity as ItemFrame).setItem(item, false)
    }

    override fun resync(entity: Entity, plugin: Plugin) {
        entity.hideThenShow(plugin)
    }
}
