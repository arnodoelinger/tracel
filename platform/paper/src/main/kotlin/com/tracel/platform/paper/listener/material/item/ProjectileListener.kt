package com.tracel.platform.paper.listener.material.item

import com.tracel.annotations.Observes
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.items.ProjectileCapture
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.game.item.thrownItem
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.toPlace
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.ProjectileLaunchEvent
import org.bukkit.event.player.PlayerPickupArrowEvent
import org.bukkit.projectiles.BlockProjectileSource
import net.minecraft.world.entity.projectile.Projectile as GameProjectile

/**
 * Projectile listener.
 */
class ProjectileListener(capture: EventCapture, private val projectiles: ProjectileCapture) : TracelListener(capture) {
    @Observes
    fun onLaunch(event: ProjectileLaunchEvent) {
        val projectile = event.entity
        if (restoring) return
        val item = projectile.thrownItem ?: return
        when (val shooter = projectile.shooter) {
            is Player -> projectiles.shot(
                projectile = projectile.uniqueId,
                at = projectile.place,
                item = item,
                shooter = shooter.pockets(),
            )

            null, is BlockProjectileSource -> projectiles.dispensed(projectile.uniqueId, projectile.place, item)
        }
    }

    @Observes
    fun onPickup(event: PlayerPickupArrowEvent) {
        val arrow = event.arrow
        projectiles.picked(
            projectile = arrow.uniqueId,
            at = arrow.place,
            // Creative-only arrows were never booked; moving them out would be rejected; fall through to reconcile mint
            item = arrow.thrownItem ?: return,
            player = event.player.pockets(),
        )
    }

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveEvent) {
        val projectile = event.entity as? Projectile ?: return
        when (event.cause) {
            EntityRemoveEvent.Cause.PICKUP,
            EntityRemoveEvent.Cause.UNLOAD,
            EntityRemoveEvent.Cause.PLAYER_QUIT,
                -> Unit

            else -> projectiles.perished(projectile.uniqueId, projectile.place)
        }
    }

    private val Projectile.thrownItem: ItemKey? get() = (handle as GameProjectile).thrownItem
    private val Projectile.place: Place get() = checkNotNull(location.toPlace())
}
