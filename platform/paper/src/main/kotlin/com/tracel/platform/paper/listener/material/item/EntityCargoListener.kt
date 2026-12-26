package com.tracel.platform.paper.listener.material.item

import com.tracel.annotations.Observes
import com.tracel.annotations.Unstable
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.game.blame.breaker
import com.tracel.platform.game.item.cargo
import com.tracel.platform.game.item.toItemKey
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.block.cargo
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.items.toItemKey
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityPlaceEvent
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.hanging.HangingBreakEvent
import org.bukkit.event.hanging.HangingPlaceEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.vehicle.VehicleCreateEvent
import org.bukkit.event.vehicle.VehicleDestroyEvent
import java.util.*

/**
 * Entity cargo listener.
 *
 * Unstable because of strange tick handling.
 */
@Unstable
class EntityCargoListener(
    capture: EventCapture,
    private val hulls: HullCapture,
    private val triggers: RedstoneTrigger,
) : TracelListener(capture) {
    private val byPlayer = tickSet<UUID>(RECENT_TICKS)

    @Observes
    fun onPlace(event: EntityPlaceEvent) {
        val player = event.player ?: return hulls.dispensed(event.entity.hull())
        byPlayer.mark(event.entity.uniqueId)
        // the hand it came from: a boat placed from the off hand is not the sword in the main hand
        hulls.placed(event.entity.hull(), player.pockets(), player.inventory.getItem(event.hand).toItemKey())
    }

    @Observes
    fun onVehicleCreate(event: VehicleCreateEvent) {
        if (!byPlayer.remove(event.vehicle.uniqueId)) hulls.dispensed(event.vehicle.hull())
    }

    @Observes
    fun onHangingPlace(event: HangingPlaceEvent) {
        val player = event.player ?: return
        hulls.placed(event.entity.hull(), player.pockets(), event.itemStack?.toItemKey() ?: return)
    }

    @Observes
    fun onVehicleDestroy(event: VehicleDestroyEvent) = destroyed(event.vehicle, event.attacker as? Player)

    @Observes
    fun onDeath(event: EntityDeathEvent) {
        // PlayerDeathEvent is EntityDeathEvent and Player is InventoryHolder.
        // Treating pockets as hull cargo will dupe drops.
        // DeathDropListener.onPlayerDeath owns player death.
        if (event.entity is Player) return

        withholdManagedCargo(event)
        destroyed(event.entity, event.entity.killer)
    }

    private fun withholdManagedCargo(event: EntityDeathEvent) {
        val cargo = event.entity.handle.cargo
        if (cargo.isEmpty()) return

        val owed = HashMap<ItemKey, Long>()
        for (stack in cargo) owed.merge(stack.toItemKey(), stack.count.toLong(), Long::plus)

        val drops = event.drops.iterator()
        while (drops.hasNext()) {
            val stack = drops.next()
            val left = owed[stack.toItemKey()] ?: continue
            if (left <= 0L) continue
            if (stack.amount <= left) {
                owed[stack.toItemKey()] = left - stack.amount
                drops.remove()
            } else {
                stack.amount -= left.toInt()
                owed[stack.toItemKey()] = 0L
            }
        }
    }

    @Observes
    fun onHangingBreak(event: HangingBreakEvent) {
        // HangingBreakByEntityEvent extends HangingBreakEvent; handling both released the painting twice
        val blame = triggers.breaker(
            entity = event.entity.handle,
            by = (event as? HangingBreakByEntityEvent)?.remover?.handle,
            blast = event.cause == HangingBreakEvent.RemoveCause.EXPLOSION,
        )
        hulls.destroyed(event.entity.hull(), blame?.who)
    }

    private fun destroyed(entity: Entity, by: Player?) =
        hulls.destroyed(entity.hull(), by?.let { HolderId.Player(it.uniqueId) } ?: HitActor.of(entity.uniqueId))

    @Observes
    fun onInteract(event: PlayerInteractEntityEvent) {
        if (event.rightClicked !is ArmorStand) hulls.changing(event.rightClicked.hull(), event.player.pockets())
    }

    @Observes
    fun onArmorStand(event: PlayerArmorStandManipulateEvent) =
        hulls.changing(event.rightClicked.hull(), event.player.pockets())

    companion {
        private const val RECENT_TICKS = 100L
    }
}
