package com.tracel.platform.paper.listener.material.inventory

import com.tracel.annotations.Observes
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.isLedgered
import com.tracel.platform.paper.capture.items.toItemKey
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerItemDamageEvent
import org.bukkit.event.player.PlayerItemMendEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.Damageable

/**
 * Durability the item key does not carry, written down against the tool's lot.
 */
class WearListener(capture: EventCapture) : TracelListener(capture) {
    @Observes
    fun onDamage(event: PlayerItemDamageEvent) = worn(event.player, event.item, event.damage)

    @Observes
    fun onMend(event: PlayerItemMendEvent) = worn(event.player, event.item, -event.repairAmount)

    private fun worn(player: Player, item: ItemStack, by: Int) {
        if (by == 0 || !player.isLedgered) return
        val before = (item.itemMeta as? Damageable)?.damage ?: return
        val after = (before + by).coerceIn(0, item.type.maxDurability.toInt())
        if (after != before) material.worn(player.pockets(), item.toItemKey(), before, after)
    }
}
