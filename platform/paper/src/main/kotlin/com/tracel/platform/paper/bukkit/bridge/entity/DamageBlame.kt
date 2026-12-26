package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.paper.bukkit.bridge.block.spot
import com.tracel.platform.paper.listener.support.recentExplosionNear
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.entity.Tameable
import org.bukkit.event.entity.EntityDamageByBlockEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent

private val ENVIRONMENTAL = setOf(
    EntityDamageEvent.DamageCause.FIRE,
    EntityDamageEvent.DamageCause.FIRE_TICK,
    EntityDamageEvent.DamageCause.LAVA,
    EntityDamageEvent.DamageCause.HOT_FLOOR,
    EntityDamageEvent.DamageCause.CONTACT,
    EntityDamageEvent.DamageCause.SUFFOCATION,
    EntityDamageEvent.DamageCause.DROWNING,
    EntityDamageEvent.DamageCause.FREEZE,
)

private val BURNS = setOf(
    EntityDamageEvent.DamageCause.LAVA,
    EntityDamageEvent.DamageCause.FIRE,
    EntityDamageEvent.DamageCause.FIRE_TICK,
)

internal data class DamageBlame(val who: HolderId?, val cause: CauseKind)

internal fun RedstoneTrigger.damageBlame(event: EntityDamageEvent): DamageBlame {
    val blast = event.cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION ||
            event.cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
    if (event is EntityDamageByEntityEvent) {
        val who = attackerOf(event.damager)
        val cause = when {
            blast -> CauseKind.EXPLOSION
            event.damager is Projectile && who != null -> CauseKind.PROJECTILE
            who is HolderId.Player -> CauseKind.PLAYER_ACTION
            else -> CauseKind.ENTITY_ACTION
        }
        // Chain dry: proximity detonations (TNT nobody lit by hand) still live on the trigger tracker
        val fallback = if (blast && who == null) recentExplosionNear(event.entity.location) else null
        return DamageBlame(who ?: fallback, cause)
    }
    if (event is EntityDamageByBlockEvent) {
        val block = event.damager
        val who = block?.let { TouchCell.touched(it.spot()) }?.let(HolderId::Player)
        return DamageBlame(who, if (blast) CauseKind.EXPLOSION else causeFor(who))
    }
    // Environmental damage has no damager; a block touched around the victim right before
    // is the only actor we have.
    if (event.cause !in ENVIRONMENTAL) return DamageBlame(null, CauseKind.NATURAL)
    val who = TouchCell.hurt(
        entity = event.entity.uniqueId,
        feet = event.entity.location.block.spot(),
        kind = if (event.cause in BURNS) "burn" else event.cause.name,
    )?.let(HolderId::Player)
    return DamageBlame(who, causeFor(who))
}

private fun RedstoneTrigger.attackerOf(damager: Entity?): HolderId? = when (damager) {
    null -> null
    is Player -> HolderId.Player(damager.uniqueId)
    is Projectile -> when (val shooter = damager.shooter) {
        is Player -> HolderId.Player(shooter.uniqueId)
        is Entity -> attackerOf(shooter)
        else -> null
    }

    else -> explosionActor(damager)
        ?: (damager as? Tameable)?.owner?.uniqueId?.let(HolderId::Player)
        ?: HolderId.Entity(damager.uniqueId)
}

private fun causeFor(who: HolderId?) = if (who == null) CauseKind.NATURAL else CauseKind.PLAYER_ACTION
