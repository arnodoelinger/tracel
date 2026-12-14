package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.model.holder.HolderId
import com.tracel.platform.paper.services.TracelServices
import org.bukkit.entity.*
import org.bukkit.entity.minecart.ExplosiveMinecart
import org.bukkit.event.entity.EntityExplodeEvent
import java.util.UUID

private sealed interface Blame {
    class Found(val who: HolderId?) : Blame
    class Via(val next: Entity) : Blame
}

/**
 * Shared blast actor.
 *
 * Crater blocks see [EntityExplodeEvent]; killed entities are damaged first.
 *
 * Follows the chain of who set what off until it ends. A chain that comes back
 * to an entity it already passed has no one behind it, and the blast
 * goes unattributed.
 */
fun TracelServices.explosionActor(entity: Entity): HolderId? {
    val passed = HashSet<UUID>()
    var at = entity
    while (passed.add(at.uniqueId)) {
        when (val step = blameStep(at)) {
            is Blame.Found -> return step.who
            is Blame.Via -> at = step.next
        }
    }
    return null
}

private fun TracelServices.blameStep(entity: Entity): Blame = when (entity) {
    is TNTPrimed -> when (val source = entity.source) {
        null -> Blame.Found(
            listeners.redstoneTriggers.recentPressNear(
                entity.world,
                entity.location.blockX,
                entity.location.blockY,
                entity.location.blockZ
            )
                ?: HitActor.builderOf(entity)
                ?: listeners.redstoneTriggers.recentExplosionNear(entity.location)
        )

        is Player -> Blame.Found(HolderId.Player(source.uniqueId))
        else -> Blame.Via(source)
    }

    // Unlit creepers are absent from the tracker; only flint ignitions are recorded
    is Creeper -> Blame.Found(listeners.redstoneTriggers.creeperIgnitedBy(entity.uniqueId))
    is Fireball -> when (val shooter = entity.shooter) {
        is Player -> Blame.Found(HolderId.Player(shooter.uniqueId))
        is Entity -> Blame.Via(shooter)
        else -> Blame.Found(HitActor.builderOf(entity))
    }

    is Player -> Blame.Found(HolderId.Player(entity.uniqueId))
    is EnderCrystal, is ExplosiveMinecart -> Blame.Found(
        HitActor.of(entity) ?: listeners.redstoneTriggers.recentExplosionNear(entity.location)
    )

    is Wither -> Blame.Found(HitActor.builderOf(entity))
    else -> Blame.Found(null)
}
