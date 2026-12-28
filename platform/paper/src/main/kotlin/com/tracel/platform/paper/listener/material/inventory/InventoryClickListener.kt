package com.tracel.platform.paper.listener.material.inventory

import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.platform.common.capture.items.HandCapture
import com.tracel.platform.game.item.stock
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.material.machine.JukeboxPlaylist
import com.tracel.platform.paper.server.block.toBlockPos
import com.tracel.platform.paper.server.items.stock
import com.tracel.platform.paper.server.items.toHolderId
import com.tracel.platform.paper.server.items.toItemKey
import org.bukkit.entity.Player
import org.bukkit.event.inventory.*
import org.bukkit.event.inventory.InventoryEvent
import org.bukkit.inventory.AnvilInventory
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
        val forged = view.topInventory is AnvilInventory && event.slotType == InventoryType.SlotType.RESULT
        reconcile(event, if (forged) CauseKind.ANVIL else CauseKind.PLAYER_ACTION)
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

    private fun reconcile(event: InventoryEvent, cause: CauseKind = CauseKind.PLAYER_ACTION) {
        val player = event.view.player as? Player ?: return
        val top = event.view.topInventory
        hands.changed(player.pockets(), listOfNotNull(top.stock(), top.playlistJukebox()?.stock()), cause)
    }
}

// A jukebox under the chest can take the disc a click put in before the click is read: read them together
private fun Inventory.playlistJukebox(): Inventory? = location?.block?.let(JukeboxPlaylist::player)
