package com.tracel.platform.fabric.capture.entity

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.fabric.capture.Act
import com.tracel.platform.fabric.capture.Acting
import com.tracel.platform.fabric.capture.block.BlockSpot
import com.tracel.platform.fabric.capture.block.explosionActor
import com.tracel.platform.fabric.capture.block.origin
import com.tracel.platform.fabric.mixin.access.ZombieVillagerAccess
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.OwnableEntity
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.projectile.Projectile

/**
 * Who is behind what became of an entity, and how it came about, if that says more than who.
 */
internal data class Blame(val who: HolderId?, val cause: CauseKind? = null)

/**
 * Whose doing it is that an entity comes or goes right now, or `null` for nobody's.
 */
internal fun behind(): Blame? {
    for (act in Acting.acts) {
        return when (act) {
            is Act.Blast -> Blame(act.by, CauseKind.EXPLOSION)
            is Act.Command -> Blame(act.run.who, act.run.cause)
            is Act.Dispensing -> Blame(act.by)
            is Act.Breaking -> byPlayer(act.player)
            is Act.Using -> byPlayer(act.player)
            is Act.Touching -> byPlayer(act.player)
            is Act.Turning -> turner(act.mob)?.let { Blame(it) } ?: continue
            is Act.Living -> when (val entity = act.entity) {
                is Projectile -> (entity.owner as? ServerPlayer)?.let { Blame(HolderId.Player(it.uuid), CauseKind.PROJECTILE) }
                is Animal -> entity.loveCause?.let(::byPlayer)
                else -> null
            }
            else -> continue
        }
    }
    return null
}

/**
 * Whether a player, a command or a dispenser is making a mob now, not merely fighting one.
 * Whoever comes of a mob that was somebody's is theirs too.
 */
internal val isMaking: Boolean
    get() = when (val act = Acting.acts.firstOrNull { it !== Act.Answering }) {
        is Act.Using, is Act.Command, is Act.Dispensing -> true
        is Act.Touching -> !act.hits
        is Act.Living, is Act.Turning -> behind() != null
        else -> false
    }

/**
 * Who hurts [victim] with [source], and how.
 */
internal fun RedstoneTrigger.damageBlame(victim: Entity, source: DamageSource): Blame {
    val blast = source.`is`(DamageTypeTags.IS_EXPLOSION)
    val direct = source.directEntity
    if (direct != null || blast) {
        val who = direct?.let(::attackerOf)
            ?: Acting.acts.firstNotNullOfOrNull { it as? Act.Blast }?.by
            ?: if (blast) recentExplosionNear(victim.origin) else null
        val cause = when {
            blast -> CauseKind.EXPLOSION
            direct is Projectile && who != null -> CauseKind.PROJECTILE
            who is HolderId.Player -> CauseKind.PLAYER_ACTION
            else -> CauseKind.ENTITY_ACTION
        }
        return Blame(who, cause)
    }
    Acting.acts.firstNotNullOfOrNull { it as? Act.Command }?.let { return Blame(it.run.who, it.run.cause) }
    // Nobody hits it, so whoever touched a block around it right before is the only one there is
    val who = TouchCell.hurt(
        entity = victim.uuid,
        feet = BlockSpot(victim.level() as ServerLevel, victim.blockPosition()),
        kind = if (source.`is`(DamageTypeTags.IS_FIRE)) "burn" else source.msgId,
    )?.let(HolderId::Player)
    return Blame(who, causeOr(who, CauseKind.NATURAL))
}

private fun RedstoneTrigger.attackerOf(entity: Entity): HolderId = when (entity) {
    is ServerPlayer -> HolderId.Player(entity.uuid)
    is Projectile if entity.owner != null -> attackerOf(entity.owner!!)
    else -> explosionActor(entity)
        ?: (entity as? OwnableEntity)?.ownerReference?.uuid?.let(HolderId::Player)
        ?: HolderId.Entity(entity.uuid)
}

private fun turner(mob: Entity): HolderId? =
    (mob as? ZombieVillagerAccess)?.`tracel$healer`()?.let(HolderId::Player) ?: mob.madeBy

private fun byPlayer(player: ServerPlayer) = Blame(HolderId.Player(player.uuid))
