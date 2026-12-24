package com.tracel.platform.paper.listener.material.machine

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.paper.bukkit.item.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import org.bukkit.block.Crafter
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.inventory.Inventory
import java.util.concurrent.ConcurrentHashMap

/**
 * Hopper transfer listener.
 */
class HopperListener(capture: EventCapture, private val frozen: FreezeGuard) : TracelListener(capture) {
    private val seeding = ConcurrentHashMap.newKeySet<HolderId>()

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
        val pos = BlockPos(WorldId(at.world.uid), at.blockX, at.blockY, at.blockZ)

        // Paper (for some reason, maybe for optimization) shrinks the source slot to the one item for the event's sake, so
        // no read now is the truth.
        val moved = event.item.toItemKey() to event.item.amount.toLong()
        val seedSource = !material.seeded(source) && seeding.add(source)
        val seedDestination = !material.seeded(destination) && seeding.add(destination)
        if (seedSource || seedDestination) {
            val from = event.source.real()
            val into = event.destination.real()
            later(at) {
                if (seedSource) material.opened(
                    deed = Deed(CauseKind.NATURAL, at = pos),
                    holder = source,
                    totals = from.toItemTotals().shifted(moved, +1),
                    baseline = true,
                )
                if (seedDestination) material.opened(
                    deed = Deed(CauseKind.NATURAL, at = pos),
                    holder = destination,
                    totals = into.toItemTotals().shifted(moved, -1),
                    baseline = true,
                )
                seeding -= source
                seeding -= destination
            }
        }
        material.automation.settleLater(at, CauseKind.HOPPER, mapOf(source to event.source, destination to event.destination))
    }
}

private fun Inventory.real(): Inventory = runCatching { getHolder(false)?.inventory }.getOrNull() ?: this

private fun Map<ItemKey, Long>.shifted(moved: Pair<ItemKey, Long>, sign: Int): Map<ItemKey, Long> {
    val out = HashMap(this)
    val qty = (out[moved.first] ?: 0L) + sign * moved.second
    if (qty > 0L) out[moved.first] = qty else out.remove(moved.first)
    return out
}
