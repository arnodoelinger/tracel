package com.tracel.platform.paper.listener.material.inventory

import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.items.HandCapture
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.world.at
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.CargoStock
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.entity.Player
import org.bukkit.event.entity.PlayerLeashEntityEvent
import org.bukkit.event.player.*
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerPickupArrowEvent

/**
 * Hand mutations listener.
 */
class HandMutationListener(
    capture: EventCapture,
    private val hands: HandCapture,
    private val logging: LoggingSettings,
) : TracelListener(capture) {
    @Observes
    fun onReturn(event: PlayerChangedWorldEvent) {
        if (!logging.at(event.from).items) material.reads.scheduleRebaseline(event.player.pockets())
    }

    @Observes
    fun onConsume(event: PlayerItemConsumeEvent) = afterTick(event.player)

    @Observes(ignoreCancelled = false)
    fun onItemBreak(event: PlayerItemBreakEvent) = hands.wornOut(event.player.pockets(), event.brokenItem.toItemKey())

    @Observes(ignoreCancelled = false)
    fun onUse(event: PlayerInteractEvent) {
        if (event.item != null) afterTick(event.player)
    }

    @Observes
    fun onUseOnEntity(event: PlayerInteractEntityEvent) {
        if (!event.player.inventory.getItem(event.hand).isEmpty) afterTick(event.player)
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
        hands.changed(player.pockets(), listOf(CargoStock(lectern)))
    }

    @Observes
    fun onGameMode(event: PlayerGameModeChangeEvent) {
        material.reads.scheduleRebaseline(event.player.pockets())
    }

    @Observes
    fun onFish(event: PlayerFishEvent) {
        if (event.state == PlayerFishEvent.State.CAUGHT_FISH) afterTick(event.player)
    }

    @Observes
    fun onPickupArrow(event: PlayerPickupArrowEvent) = afterTick(event.player)

    private fun afterTick(player: Player) = hands.changed(player.pockets())
}
