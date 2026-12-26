package com.tracel.platform.paper.listener.world.entity

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.riding
import com.tracel.engine.model.world.entity.vehicle
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.game.blame.blowOf
import com.tracel.platform.game.blame.damageBlame
import com.tracel.platform.game.blame.hit
import com.tracel.platform.game.capture.EntityCapture
import com.tracel.platform.game.entity.isScenery
import com.tracel.platform.game.entity.logsWorldShape
import com.tracel.platform.game.entity.toShape
import com.tracel.platform.paper.capture.*
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.SelfManagedLink
import com.tracel.platform.paper.server.entity.*
import com.tracel.platform.paper.server.handle
import io.papermc.paper.event.player.PlayerNameEntityEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import org.bukkit.entity.*
import org.bukkit.event.entity.*
import org.bukkit.event.player.*
import org.bukkit.event.vehicle.VehicleDamageEvent
import org.bukkit.inventory.InventoryHolder
import java.util.*
import org.bukkit.entity.ArmorStand as BukkitArmorStand

/**
 * What becomes of an entity while it lives: hurt, tamed, named, led about.
 */
internal class EntityChangeListener(
    capture: EventCapture,
    private val entities: EntityCapture,
    private val births: Births,
    private val triggers: RedstoneTrigger,
) : TracelListener(capture) {
    @Observes(ignoreCancelled = false)
    fun onPlayerAttack(event: PrePlayerAttackEntityEvent) {
        val entity = event.attacked.handle
        if (!restoring && entity.isScenery) HitActor.hit(entity, HolderId.Player(event.player.uniqueId))
    }

    @Observes
    fun onDamaged(event: EntityDamageEvent) {
        val victim = event.entity.handle
        if (restoring || !victim.logsWorldShape) return
        val blame = triggers.damageBlame(victim, event.damageSource.handle)
        if (victim is LivingEntity && victim !is ArmorStand) {
            entities.hurt(victim, blame, health = victim.health - event.finalDamage.toFloat())
        } else entities.struck(victim, blame)
    }

    @Observes
    fun onVehicleDamaged(event: VehicleDamageEvent) {
        event.attacker?.let { entities.struck(event.vehicle.handle, triggers.blowOf(it.handle)) }
    }

    @Observes
    fun onShear(event: PlayerShearEntityEvent) = births.sheared(event.entity, event.player)

    @Observes
    fun onTame(event: EntityTameEvent) = changing(event.entity, event.owner as? Player)

    @Observes
    fun onName(event: PlayerNameEntityEvent) = changing(event.entity, event.player)

    @Observes
    fun onArmorStand(event: PlayerArmorStandManipulateEvent) = changing(event.rightClicked, event.player)

    @Observes
    fun onRightClickEntity(event: PlayerInteractEntityEvent) {
        val entity = event.rightClicked
        // Those have their own events: what they carry changes with every click
        if (entity !is InventoryHolder && entity !is BukkitArmorStand) changing(entity, event.player)
    }

    @Observes
    fun onLeash(event: PlayerLeashEntityEvent) {
        val holder = event.leashHolder
        if (holder is LeashHitch) births.expect(holder, event.player)
        changing(event.entity, event.player)
    }

    @Observes
    fun onUnleash(event: EntityUnleashEvent) {
        if (event.reason == EntityUnleashEvent.UnleashReason.LEASHED_GONE) return
        changing(event.entity, (event as? PlayerUnleashEntityEvent)?.player)
    }

    @Observes(priority = Priority.HIGHEST, ignoreCancelled = false)
    fun onUnleashDrop(event: EntityUnleashEvent) {
        if (restoring || SelfManagedLink.isOurs) event.isDropLeash = false
    }

    @Observes
    fun onMount(event: EntityMountEvent) = changing(event.entity, by = null)

    @Observes
    fun onDismount(event: EntityDismountEvent) {
        val entity = event.entity.handle
        if (restoring || !entity.logsWorldShape) return
        val now = entity.toShape()
        val seated = if (now.extras.vehicle != null) now else now.copy(extras = riding(now.extras, event.dismounted.uniqueId))
        changing(event.entity, by = null, was = seated)
    }

    private fun changing(entity: Entity, by: Player?, was: EntityShape? = null) {
        if (!SelfManagedLink.isOurs) entities.changing(
            entity = entity.handle,
            by = by?.let { HolderId.Player(it.uniqueId) },
            was = was,
        )
    }
}
