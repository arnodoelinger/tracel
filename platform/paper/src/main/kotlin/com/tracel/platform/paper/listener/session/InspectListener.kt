package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.api.paper.place
import com.tracel.platform.common.lookup.Inspector
import com.tracel.platform.common.lookup.InspectorState
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.command.PaperCaller
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.player.*
import org.bukkit.inventory.EquipmentSlot

/**
 * The inspector.
 */
internal class InspectListener(
    capture: EventCapture,
    private val inspectors: InspectorState,
    private val inspector: Inspector,
) : TracelListener(capture) {
    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onInteract(event: PlayerInteractEvent) {
        if (event.action == Action.PHYSICAL) return
        val player = event.player
        if (!player.inspecting()) return

        event.isCancelled = true
        event.denyUse()

        if (event.action != Action.RIGHT_CLICK_BLOCK && event.action != Action.LEFT_CLICK_BLOCK) return
        val block = event.clickedBlock ?: return
        if (event.hand != EquipmentSlot.HAND) return

        inspector.inspect(PaperCaller(player), block.place)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onUseEntity(event: PlayerInteractEntityEvent) {
        if (!event.player.inspecting()) return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        val entity = event.rightClicked
        inspector.inspect(PaperCaller(event.player), entity.location.block.place, entity.uniqueId)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onUseEntityAt(event: PlayerInteractAtEntityEvent) {
        event.cancel(event.player)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onArmorStand(event: PlayerArmorStandManipulateEvent) {
        event.cancel(event.player)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onStrike(event: EntityDamageByEntityEvent) {
        val player = event.damager as? Player ?: return
        if (!player.inspecting()) return
        event.isCancelled = true
        inspector.inspect(PaperCaller(player), event.entity.location.block.place, event.entity.uniqueId)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onHangingBreak(event: HangingBreakByEntityEvent) {
        val player = event.remover as? Player ?: return
        event.cancel(player)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onPlace(event: BlockPlaceEvent) {
        event.cancel(event.player)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onBreak(event: BlockBreakEvent) {
        event.cancel(event.player)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onEmpty(event: PlayerBucketEmptyEvent) {
        event.cancel(event.player)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onFill(event: PlayerBucketFillEvent) {
        event.cancel(event.player)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onBucketEntity(event: PlayerBucketEntityEvent) {
        event.cancel(event.player)
    }

    @Observes(priority = Priority.NORMAL, ignoreCancelled = false)
    fun onQuit(event: PlayerQuitEvent) {
        inspectors.clear(event.player.uniqueId)
        inspector.forget(event.player.uniqueId)
    }

    private fun Player.inspecting(): Boolean = inspectors.isActive(uniqueId)

    private fun Cancellable.cancel(player: Player) {
        if (player.inspecting()) isCancelled = true
    }
}
