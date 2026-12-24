package com.tracel.platform.paper.listener.material.place

import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.paper.bukkit.bridge.block.accountMovesTo
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.ledger.cargoSlots
import com.tracel.platform.paper.bukkit.ledger.resyncCargo
import com.tracel.platform.paper.bukkit.ledger.takeAll
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.lectern.LecternPages
import com.tracel.platform.paper.listener.world.entity.ExplosionListener
import org.bukkit.block.ShulkerBox
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent

/**
 * Container break listener.
 *
 * Player [BlockBreakEvent] only. Explosions empty cargo in [ExplosionListener].
 */
class ContainerListener(capture: EventCapture) : TracelListener(capture) {
    @Observes
    fun onTakeBook(event: PlayerTakeLecternBookEvent) {
        LecternPages.left(event.lectern.block.toBlockPos(), event.lectern.page)
    }

    @Observes
    fun onBreak(event: BlockBreakEvent) {
        if (event.block.state is ShulkerBox) {
            packShulker(event)
            return
        }
        val slots = event.block.cargoSlots() ?: return
        val holder = event.block.toHolderId()
        val causedBy = HolderId.Player(event.player.uniqueId)
        val epochMillis = System.currentTimeMillis()
        val dropLocation = event.block.location.add(0.5, 0.5, 0.5)

        // Where each stack lay
        material.layouts.capture(holder, slots)

        // Clear now: the ledger read is too late for vanilla's spill.
        // Read first; respawning only ledgered lots deleted chests nobody had opened since plugin start.
        val removed = slots.takeAll()
        event.block.resyncCargo()

        val movesTo = event.block.accountMovesTo()
        material.dropping(
            deed = Deed(CauseKind.BLOCK_BREAK, causedBy, millis = epochMillis),
            holder = holder,
            at = dropLocation,
            removed = removed,
            andThen = movesTo?.let { to -> { material.relocate(holder, to) } },
        )
    }

    private fun packShulker(event: BlockBreakEvent) {
        val drop = runCatching { event.block.getDrops(event.player.inventory.itemInMainHand, event.player) }.getOrNull()
            ?.firstOrNull { it.type == event.block.type } ?: return
        material.packedShulker(
            deed = Deed(CauseKind.BLOCK_BREAK, HolderId.Player(event.player.uniqueId), event.block.toBlockPos()),
            block = event.block,
            drop = drop,
        )
    }
}
