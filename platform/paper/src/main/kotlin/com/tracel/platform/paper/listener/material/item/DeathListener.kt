package com.tracel.platform.paper.listener.material.item

import com.tracel.annotations.Observes
import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.platform.paper.bukkit.bridge.entity.HitActor
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.item.addTo
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.drop.BlockRelease
import com.tracel.platform.paper.listener.support.flow.causeOr
import com.tracel.platform.paper.listener.support.flow.isLedgeredHolder
import com.tracel.platform.paper.services.TracelServices
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.inventory.ItemStack

/**
 * Death cargo listener.
 */
class DeathListener(services: TracelServices) : TracelListener(services) {
    @Observes
    fun onPlayerDeath(event: PlayerDeathEvent) {
        val player = event.entity
        material.died(player.uniqueId)
        if (!player.isLedgeredHolder()) return

        val dropped = event.drops.totals()
        if (dropped.isEmpty()) return

        val holder = HolderId.Player(player.uniqueId)
        val at = player.location
        val killer = player.killer?.let { HolderId.Player(it.uniqueId) }

        material.releasing(
            releases = listOf(BlockRelease(holder, at.world, at.blockX, at.blockY, at.blockZ, dropped)),
            cause = CauseKind.PLAYER_ACTION,
            causedBy = killer ?: holder,
            at = player.toBlockPos(),
        )
    }

    @Observes
    fun onEntityDeath(event: EntityDeathEvent) {
        if (event.entity is Player) return
        if (event.drops.isEmpty()) return

        val entity = event.entity
        val at = entity.location
        val killer = entity.killer?.let { HolderId.Player(it.uniqueId) } ?: HitActor.of(entity)

        material.releasing(
            releases = listOf(
                BlockRelease(
                    HolderId.Entity(entity.uniqueId),
                    at.world,
                    at.blockX,
                    at.blockY,
                    at.blockZ
                )
            ),
            cause = causeOr(killer, CauseKind.NATURAL),
            causedBy = killer,
            at = entity.toBlockPos(),
        )
    }

    private fun List<ItemStack>.totals(): Map<ItemKey, Long> {
        val out = HashMap<ItemKey, Long>()
        for (stack in this) stack.addTo(out)
        return out
    }
}
