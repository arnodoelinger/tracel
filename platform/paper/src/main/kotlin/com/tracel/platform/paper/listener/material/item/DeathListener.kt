package com.tracel.platform.paper.listener.material.item

import com.tracel.annotations.Observes
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.items.HandCapture
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.paper.bukkit.bridge.entity.of
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.PlayerDeathEvent

/**
 * Death cargo listener.
 */
class DeathListener(
    capture: EventCapture,
    private val hands: HandCapture,
    private val hulls: HullCapture,
) : TracelListener(capture) {
    @Observes
    fun onPlayerDeath(event: PlayerDeathEvent) =
        hands.died(event.entity.pockets(), event.entity.killer?.uniqueId, event.drops.toItemTotals())

    @Observes
    fun onEntityDeath(event: EntityDeathEvent) {
        val entity = event.entity
        if (entity is Player || event.drops.isEmpty()) return
        hulls.died(entity.hull(), entity.killer?.let { HolderId.Player(it.uniqueId) } ?: HitActor.of(entity))
    }
}
