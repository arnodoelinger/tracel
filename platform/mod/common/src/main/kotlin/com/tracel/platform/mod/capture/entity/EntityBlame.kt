package com.tracel.platform.mod.capture.entity

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.game.blame.Blame
import com.tracel.platform.game.blame.damageBlame
import com.tracel.platform.game.blame.madeBy
import com.tracel.platform.mod.capture.Act
import com.tracel.platform.mod.capture.Acting
import com.tracel.platform.mod.mixin.access.ZombieVillagerAccess
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.projectile.Projectile

/**
 * Whose doing it is that an entity comes or goes right now, or `null` for nobody's.
 */
internal fun behind(): Blame? {
    for (act in Acting.acts) {
        return when (act) {
            is Act.Blast -> Blame(act.by, CauseKind.EXPLOSION)
            is Act.Command -> Blame(act.run.who, act.run.cause)
            is Act.Dispensing -> Blame(act.by)
            is Act.Breaking -> Blame.byPlayer(act.player.uuid)
            is Act.Using -> Blame.byPlayer(act.player.uuid)
            is Act.Touching -> Blame.byPlayer(act.player.uuid)
            is Act.Turning -> turner(act.mob)?.let { Blame(it) } ?: continue
            is Act.Living -> when (val entity = act.entity) {
                is Projectile -> (entity.owner as? ServerPlayer)?.let { Blame(HolderId.Player(it.uuid), CauseKind.PROJECTILE) }
                is Animal -> entity.loveCause?.let { Blame.byPlayer(it.uuid) }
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
internal fun RedstoneTrigger.damageBlame(victim: Entity, source: DamageSource): Blame =
    damageBlame(victim, source, blaster = Acting.acts.firstNotNullOfOrNull { it as? Act.Blast }?.by)

private fun turner(mob: Entity): HolderId? =
    (mob as? ZombieVillagerAccess)?.`tracel$healer`()?.let(HolderId::Player) ?: mob.madeBy
