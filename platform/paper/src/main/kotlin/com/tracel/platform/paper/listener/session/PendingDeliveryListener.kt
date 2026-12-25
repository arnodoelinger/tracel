package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.platform.paper.bukkit.rollback.material.apply.applyPending
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.features.rollback.MaterialRestorer
import com.tracel.platform.paper.features.rollback.StructureRestorer
import com.tracel.platform.paper.listener.TracelListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerRespawnEvent

private const val RESPAWN_SETTLE_TICKS = 2L
private const val JOIN_SETTLE_TICKS = 20L

/**
 * Flush offline rollback deliveries on join, and pull a player out of whatever a rollback built on them.
 */
class PendingDeliveryListener(
    capture: EventCapture,
    private val scope: CoroutineScope,
    private val structureRestorer: StructureRestorer,
    private val restorer: MaterialRestorer,
) : TracelListener(capture) {
    @Observes(priority = Priority.NORMAL, ignoreCancelled = false)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        deliver(player)
        later(player, JOIN_SETTLE_TICKS) { scope.launch { structureRestorer.rescueJoined(player.uniqueId) } }
    }

    // Folia never fires the post-respawn event; the player is back in the world a couple of ticks after this one
    @Observes(priority = Priority.NORMAL, ignoreCancelled = false)
    fun onRespawn(event: PlayerRespawnEvent) {
        val player = event.player
        material.reads.respawned(player.uniqueId)
        later(player, RESPAWN_SETTLE_TICKS) { deliver(player) }
    }

    private fun deliver(player: Player) {
        scope.launch { restorer.applyPending(player) }
    }
}
