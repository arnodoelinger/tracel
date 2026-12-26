package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.toHolderId
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.ItemMergeEvent
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryInteractEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent

/**
 * Holds players and piles a rollback is moving, for the moment between the ledger committing and the
 * items physically leaving.
 */
class FreezeGuardListener(capture: EventCapture, private val frozen: FreezeGuard) : TracelListener(capture) {
    @Observes(priority = Priority.HIGHEST)
    fun holdClick(event: InventoryClickEvent) = holdInventory(event)

    @Observes(priority = Priority.HIGHEST)
    fun holdDrag(event: InventoryDragEvent) = holdInventory(event)

    @Observes(priority = Priority.HIGHEST)
    fun holdDrop(event: PlayerDropItemEvent) {
        if (frozenPlayer(event.player)) event.isCancelled = true
    }

    @Observes(priority = Priority.HIGHEST)
    fun holdSwap(event: PlayerSwapHandItemsEvent) {
        if (frozenPlayer(event.player)) event.isCancelled = true
    }

    @Observes(priority = Priority.HIGHEST)
    fun holdPickup(event: EntityPickupItemEvent) {
        val taker = event.entity
        val takerFrozen = if (taker is Player) frozenPlayer(taker) else frozen(HolderId.Entity(taker.uniqueId))
        if (takerFrozen || frozen(HolderId.ItemEntity(event.item.uniqueId))) event.isCancelled = true
    }

    @Observes(priority = Priority.HIGHEST)
    fun holdMerge(event: ItemMergeEvent) {
        if (frozen(HolderId.ItemEntity(event.entity.uniqueId)) || frozen(HolderId.ItemEntity(event.target.uniqueId))) event.isCancelled = true
    }

    private fun holdInventory(event: InventoryInteractEvent) {
        if (frozenPlayer(event.whoClicked as? Player) || frozen(event.view.topInventory.toHolderId())) event.isCancelled = true
    }

    private fun frozenPlayer(player: Player?): Boolean = player != null && frozen(HolderId.Player(player.uniqueId))

    private fun frozen(holder: HolderId?): Boolean = holder != null && frozen isFrozen holder
}

/**
 * Cancels [event] when it touches [holder] and [holder] is frozen.
 */
internal fun FreezeGuard.cancelIfFrozen(holder: HolderId?, event: Cancellable) {
    if (holder != null && isFrozen(holder)) event.isCancelled = true
}
