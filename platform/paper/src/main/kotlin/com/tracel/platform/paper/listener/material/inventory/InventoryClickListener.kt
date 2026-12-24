package com.tracel.platform.paper.listener.material.inventory

import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.item.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.bukkit.item.transientInputs
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.cargo.JukeboxPlaylist
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.drop.ContainerDrop
import org.bukkit.entity.Player
import org.bukkit.event.inventory.*
import org.bukkit.event.inventory.InventoryInteractEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.Inventory

/**
 * Inventory click listener.
 *
 * Diff after the click; never interpret click types.
 */
class InventoryClickListener(capture: EventCapture) : TracelListener(capture) {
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
            val from = view.topInventory.toHolderId()
            val stack = event.currentItem
            if ((from is HolderId.Block || from is HolderId.Entity) && stack != null && !stack.type.isAir) {
                ContainerDrop.expect(player.uniqueId, from, stack.toItemKey())
            }
        }
        material.reads.scheduleReconcile(
            player = player,
            inventories = listOfNotNull(view.topInventory, view.bottomInventory, view.topInventory.playlistJukebox())
        )
    }

    @Observes
    fun onDrag(event: InventoryDragEvent) = reconcile(event)

    @Observes
    fun onCreative(event: InventoryCreativeEvent) = reconcile(event)

    private fun reconcile(event: InventoryInteractEvent) {
        val player = event.whoClicked as? Player ?: return
        val view = event.view
        material.reads.scheduleReconcile(
            player = player,
            inventories = listOfNotNull(view.topInventory, view.bottomInventory, view.topInventory.playlistJukebox())
        )
    }

    @Observes
    fun onOpen(event: InventoryOpenEvent) {
        val top = event.inventory
        if (top is CraftingInventory || top.transientInputs() != null) return
        val holder = top.toHolderId() ?: return
        if (holder !is HolderId.Block && holder !is HolderId.Entity) return
        material.opened(Deed(CauseKind.NATURAL, at = top.location?.block?.toBlockPos()), holder, top.toItemTotals())
    }

    @Observes
    fun onClose(event: InventoryCloseEvent) {
        val player = event.player as? Player ?: return
        material.reads.scheduleReconcile(
            player = player,
            inventories = listOfNotNull(event.view.topInventory, player.inventory, event.view.topInventory.playlistJukebox())
        )
    }
}

// A jukebox under the chest can take the disc a click put in before the click is read: read them together
private fun Inventory.playlistJukebox(): Inventory? = location?.block?.let(JukeboxPlaylist::player)
