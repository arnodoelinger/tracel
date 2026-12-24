package com.tracel.platform.paper.listener.material.item

import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.item.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.drop.BlockRelease
import com.tracel.platform.paper.listener.support.flow.causeOr
import com.tracel.platform.paper.listener.support.flow.worldgenMintFlows
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockDispenseLootEvent
import org.bukkit.event.world.LootGenerateEvent

/**
 * Loot event listener.
 */
class LootCaptureListener(capture: EventCapture) : TracelListener(capture) {
    @Observes
    fun onGenerate(event: LootGenerateEvent) {
        val inventory = event.inventoryHolder?.inventory ?: return
        val holder = inventory.toHolderId() ?: return
        val totals = event.loot.toItemTotals()
        if (totals.isEmpty()) return
        val by = (event.entity as? Player)?.let { HolderId.Player(it.uniqueId) }
        val at = inventory.location?.block?.toBlockPos()
        for ([item, count] in totals) material.adjust(holder, item, count)
        material.book(Deed(causeOr(by, CauseKind.NATURAL), by, at), worldgenMintFlows(totals, holder))
    }

    @Observes
    fun onDispenseLoot(event: BlockDispenseLootEvent) {
        val totals = event.dispensedLoot.toItemTotals()
        if (totals.isEmpty()) return
        val block = event.block
        val by = event.player?.let { HolderId.Player(it.uniqueId) }
        material.releasing(
            deed = Deed(causeOr(by, CauseKind.NATURAL), by, block.toBlockPos()),
            releases = listOf(BlockRelease(block.toHolderId(), block.world, block.x, block.y, block.z, totals)),
        )
    }
}
