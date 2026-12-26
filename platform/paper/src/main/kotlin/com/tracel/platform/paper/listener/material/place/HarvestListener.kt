package com.tracel.platform.paper.listener.material.place

import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.material.drop.BlockRelease
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.capture.entity.toBlockPos
import com.tracel.platform.paper.capture.items.toItemTotals
import com.tracel.platform.paper.listener.TracelListener
import io.papermc.paper.event.block.PlayerShearBlockEvent
import org.bukkit.block.Block
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockShearEntityEvent
import org.bukkit.event.player.PlayerHarvestBlockEvent
import org.bukkit.event.player.PlayerShearEntityEvent
import org.bukkit.inventory.ItemStack

/**
 * Harvest listener.
 */
class HarvestListener(capture: EventCapture) : TracelListener(capture) {
    @Observes
    fun onHarvest(event: PlayerHarvestBlockEvent) = cut(event.harvestedBlock, event.player, event.itemsHarvested)

    @Observes
    fun onShearBlock(event: PlayerShearBlockEvent) = cut(event.block, event.player, event.drops)

    @Observes
    fun onShearEntity(event: PlayerShearEntityEvent) =
        shorn(event.entity, Deed(CauseKind.PLAYER_ACTION, HolderId.Player(event.player.uniqueId)), event.drops)

    @Observes
    fun onDispenserShear(event: BlockShearEntityEvent) = shorn(event.entity, Deed(CauseKind.NATURAL), event.drops)

    private fun cut(block: Block, player: Player, drops: List<ItemStack>) {
        // Age change is world log; without it rollback took berries and left a still-stripped bush
        shape.reread(Reason.byPlayer(player.uniqueId), listOf(block))
        val at = block.toBlockPos()
        yielded(Deed(CauseKind.PLAYER_ACTION, HolderId.Player(player.uniqueId), at), HolderId.Block(at), drops)
    }

    private fun shorn(entity: Entity, deed: Deed, drops: List<ItemStack>) =
        yielded(Deed(deed.cause, deed.by, entity.toBlockPos()), HolderId.Entity(entity.uniqueId), drops)

    private fun yielded(deed: Deed, from: HolderId, drops: List<ItemStack>) {
        val totals = drops.toItemTotals()
        if (totals.isNotEmpty()) material.releasing(deed, listOf(BlockRelease(from, checkNotNull(deed.at), totals)))
    }
}
