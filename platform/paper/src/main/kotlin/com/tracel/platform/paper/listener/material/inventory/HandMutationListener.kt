package com.tracel.platform.paper.listener.material.inventory

import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.world.at
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.item.isSpawnEgg
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.flow.DESTROYED_SINK
import com.tracel.platform.paper.listener.support.flow.isLedgeredHolder
import org.bukkit.entity.Player
import org.bukkit.event.entity.PlayerLeashEntityEvent
import org.bukkit.event.player.*
import org.bukkit.inventory.InventoryHolder

/**
 * Hand mutations listener.
 */
class HandMutationListener(capture: EventCapture, private val logging: LoggingSettings) : TracelListener(capture) {
    @Observes
    fun onReturn(event: PlayerChangedWorldEvent) {
        if (!logging.at(event.from).items) material.reads.scheduleRebaseline(event.player)
    }

    @Observes
    fun onConsume(event: PlayerItemConsumeEvent) = afterTick(event.player)

    @Observes(ignoreCancelled = false)
    fun onItemBreak(event: PlayerItemBreakEvent) {
        val player = event.player
        if (!player.isLedgeredHolder()) return
        val holder = HolderId.Player(player.uniqueId)
        val itemKey = event.brokenItem.toItemKey()
        material.adjust(holder, itemKey, -1L)
        material.move(Deed(CauseKind.PLAYER_ACTION, holder, player.toBlockPos()), itemKey, 1L, holder, DESTROYED_SINK)
    }

    @Observes(ignoreCancelled = false)
    fun onEgg(event: PlayerInteractEvent) {
        if (event.item?.type?.isSpawnEgg() == true) afterTick(event.player)
    }

    @Observes
    fun onEggOnMob(event: PlayerInteractEntityEvent) {
        val hand = event.player.inventory.getItem(event.hand)
        if (hand.type.isSpawnEgg()) afterTick(event.player)
    }

    @Observes
    fun onEditBook(event: PlayerEditBookEvent) = afterTick(event.player)

    @Observes
    fun onBucketEntity(event: PlayerBucketEntityEvent) = afterTick(event.player)

    @Observes
    fun onBucketEmpty(event: PlayerBucketEmptyEvent) = afterTick(event.player)

    @Observes
    fun onBucketFill(event: PlayerBucketFillEvent) = afterTick(event.player)

    @Observes
    fun onLeash(event: PlayerLeashEntityEvent) = afterTick(event.player)

    @Observes
    fun onUnleash(event: PlayerUnleashEntityEvent) = afterTick(event.player)

    @Observes
    fun onTakeLecternBook(event: PlayerTakeLecternBookEvent) {
        val player = event.player
        val lectern = event.lectern.block
        shape.reread(
            action = ActionKind.BLOCK_CHANGE,
            cause = CauseKind.PLAYER_ACTION,
            causedBy = HolderId.Player(player.uniqueId),
            blocks = listOf(lectern),
        )
        val inventory = (lectern.getState(false) as? InventoryHolder)?.inventory
        material.reads.scheduleReconcile(player, listOfNotNull(inventory, player.inventory))
    }

    @Observes
    fun onGameMode(event: PlayerGameModeChangeEvent) {
        material.reads.scheduleRebaseline(event.player)
    }

    private fun afterTick(player: Player) {
        if (!player.isLedgeredHolder()) return
        material.reads.scheduleReconcile(player)
    }
}
