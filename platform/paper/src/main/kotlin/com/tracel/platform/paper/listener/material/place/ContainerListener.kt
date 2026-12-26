package com.tracel.platform.paper.listener.material.place

import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.material.LecternPages
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.CargoStock
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.world.entity.ExplosionListener
import org.bukkit.block.ShulkerBox
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent

/**
 * Container break listener.
 *
 * Player [BlockBreakEvent] only. Explosions empty cargo in [ExplosionListener].
 */
class ContainerListener(capture: EventCapture, private val placed: PlacedCapture) : TracelListener(capture) {
    @Observes
    fun onTakeBook(event: PlayerTakeLecternBookEvent) {
        LecternPages.left(event.lectern.block.toBlockPos(), event.lectern.page)
    }

    @Observes
    fun onBreak(event: BlockBreakEvent) {
        if (event.block.state is ShulkerBox) return packShulker(event)
        val chest = event.block.chest() ?: return
        placed.unloaded(
            chest = chest,
            at = event.block.toBlockPos(),
            deed = Deed(CauseKind.BLOCK_BREAK, HolderId.Player(event.player.uniqueId)),
        )
    }

    private fun packShulker(event: BlockBreakEvent) {
        val block = event.block
        val drop = runCatching { block.getDrops(event.player.inventory.itemInMainHand, event.player) }.getOrNull()
            ?.firstOrNull { it.type == block.type } ?: return
        val at = block.toBlockPos()
        material.packedShulker(
            deed = Deed(CauseKind.BLOCK_BREAK, HolderId.Player(event.player.uniqueId), at),
            at = at,
            product = drop.toItemKey(),
            box = CargoStock(block),
        )
    }
}
