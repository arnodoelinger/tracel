package com.tracel.platform.paper.listener.material.inventory

import com.tracel.annotations.Observes
import com.tracel.platform.common.capture.items.HandCapture
import com.tracel.platform.game.item.stock
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.capture.items.stock
import com.tracel.platform.paper.capture.items.toHolderId
import com.tracel.platform.paper.capture.items.toItemKey
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.material.machine.JukeboxPlaylist
import org.bukkit.entity.Player
import org.bukkit.event.inventory.*
import org.bukkit.event.inventory.InventoryEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.Inventory

/**
 * Inventory click listener.
 *
 * Diff after the click; never interpret click types.
 */
class InventoryClickListener(capture: EventCapture, private val hands: HandCapture) : TracelListener(capture) {
    @Observes
    fun onClick(event: InventoryClickEvent) {
        // Only CraftItemEvent is CraftCaptureListener
        if (event is CraftItemEvent) return

        // Matrix is net-zero for the player; the craft listener reads the grid. Crafting is also a
        // furnace input or a brewing slot, and those clicks are moves like any other
        if (event.slotType == InventoryType.SlotType.CRAFTING && event.view.topInventory is CraftingInventory) return

        // InventoryCreativeEvent extends InventoryClickEvent; otherwise onCreative double-diffs
        if (event is InventoryCreativeEvent) return

        val player = event.whoClicked as? Player ?: return
        val view = event.view
        if ((event.action == InventoryAction.DROP_ALL_SLOT || event.action == InventoryAction.DROP_ONE_SLOT) && event.clickedInventory == view.topInventory) {
            val stack = event.currentItem
            if (stack != null && !stack.type.isAir) {
                view.topInventory.toHolderId()?.let { hands.throwing(player.pockets(), it, stack.toItemKey()) }
            }
        }
        reconcile(event)
    }

    @Observes
    fun onDrag(event: InventoryDragEvent) = reconcile(event)

    @Observes
    fun onCreative(event: InventoryCreativeEvent) = reconcile(event)

    @Observes
    fun onOpen(event: InventoryOpenEvent) {
        val top = event.inventory
        hands.opened(top.stock() ?: return, top.location?.block?.toBlockPos())
    }

    @Observes
    fun onClose(event: InventoryCloseEvent) = reconcile(event)

    private fun reconcile(event: InventoryEvent) {
        val player = event.view.player as? Player ?: return
        val top = event.view.topInventory
        hands.changed(player.pockets(), listOfNotNull(top.stock(), top.playlistJukebox()?.stock()))
    }
}

// A jukebox under the chest can take the disc a click put in before the click is read: read them together
private fun Inventory.playlistJukebox(): Inventory? = location?.block?.let(JukeboxPlaylist::player)
