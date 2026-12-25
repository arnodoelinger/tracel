package com.tracel.platform.paper.listener.material.machine

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.items.MachineCapture
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.item.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.goods
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.block.Crafter
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.inventory.Inventory

/**
 * Hopper transfer listener.
 */
class HopperListener(
    capture: EventCapture,
    private val machines: MachineCapture,
    private val frozen: FreezeGuard,
) : TracelListener(capture) {
    @Observes(priority = Priority.HIGHEST) // A monitor cannot cancel
    fun holdWhileRestoring(event: InventoryMoveItemEvent) {
        val source = event.source.toHolderId()
        val destination = event.destination.toHolderId()
        if (source != null && frozen isFrozen source || destination != null && frozen.isFrozen(
                destination
            )
        ) {
            event.isCancelled = true
        }
    }

    @Observes
    fun onMoveItem(event: InventoryMoveItemEvent) {
        if (event.source.holder is Crafter) return
        val source = event.source.toHolderId() ?: return
        val destination = event.destination.toHolderId() ?: return
        val at = event.destination.location ?: event.source.location ?: return
        machines.moved(
            at = at.block.toBlockPos(),
            from = Moving(source, event.source),
            into = Moving(destination, event.destination),
            goods = event.item.goods(),
        )
    }

    // Paper (for some reason, maybe for optimization) shrinks the source slot to the one item for the event's sake, so
    // no read now is the truth.
    private class Moving(override val holder: HolderId, private val inventory: Inventory) : Stock {
        override fun totals() =
            (runCatching { inventory.getHolder(false)?.inventory }.getOrNull() ?: inventory).toItemTotals()
    }
}
