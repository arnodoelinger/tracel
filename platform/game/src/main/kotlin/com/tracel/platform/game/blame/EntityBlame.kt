package com.tracel.platform.game.blame

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.Struck
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.game.cell
import com.tracel.platform.game.host
import com.tracel.platform.game.origin
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.OwnableEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.decoration.BlockAttachedEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.entity.monster.Ghast
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT
import java.util.*
import com.tracel.engine.model.world.BlockPos as Cell

private const val CHAIN = 16

/**
 * Who is behind what became of an entity, and how it came about, if that says more than who.
 */
public data class Blame(val who: HolderId?, val cause: CauseKind? = null) {
    public val fatal: Blame get() = copy(cause = cause.takeIf { it == CauseKind.EXPLOSION || it == CauseKind.PROJECTILE })

    companion {
        public fun byPlayer(player: UUID): Blame = Blame(HolderId.Player(player))
    }
}

/**
 * The block this entity is in.
 */
public val Entity.cell: Cell get() = (level() as ServerLevel).cell(blockPosition())

/**
 * Whose this entity is, by the mark its maker left on it.
 */
public var Entity.madeBy: HolderId?
    get() = host.makerOf(this)?.let(HolderId::Player)
    set(by) = host.sign(this, (by as? HolderId.Player)?.uuid)

private class StruckEntity(private val entity: Entity) : Struck {
    override val uuid: UUID get() = entity.uuid
    override val now: Long get() = host.tickOf(entity.level() as ServerLevel)
    override val fused: Boolean get() = (entity as? MinecartTNT)?.isPrimed == true
}

public fun HitActor.hit(entity: Entity, by: HolderId, projectile: Boolean = false): Unit =
    hit(StruckEntity(entity), by, projectile)

/**
 * Who set [entity] off, however long the chain.
 */
public fun RedstoneTrigger.explosionActor(entity: Entity, depth: Int = 0): HolderId? {
    val before = when (entity) {
        is ServerPlayer -> return HolderId.Player(entity.uuid)
        is PrimedTnt -> entity.owner
            ?: return recentPressNear(entity.cell) ?: entity.madeBy ?: recentExplosionNear(entity.origin)

        is Projectile -> entity.owner ?: return entity.madeBy
        is Creeper -> return creeperIgnitedBy(entity.uuid)
        is EndCrystal, is MinecartTNT -> return HitActor.of(entity.uuid) ?: recentExplosionNear(entity.origin)
        is WitherBoss -> return entity.madeBy
        else -> return null
    }
    if (depth > CHAIN) return null
    return explosionActor(before, depth + 1) ?: (before as? LivingEntity)?.let { HolderId.Entity(it.uuid) }
}

/**
 * Who is behind a blow of [entity]: its shooter, its owner, or itself.
 */
public fun RedstoneTrigger.attackerOf(entity: Entity): HolderId = when (entity) {
    is ServerPlayer -> HolderId.Player(entity.uuid)
    is Projectile if entity.owner != null -> attackerOf(entity.owner!!)
    else -> explosionActor(entity)
        ?: (entity as? OwnableEntity)?.ownerReference?.uuid?.let(HolderId::Player)
        ?: HolderId.Entity(entity.uuid)
}

/**
 * [entity] strikes, or goes off if it is a [blast].
 */
public fun RedstoneTrigger.blowOf(entity: Entity, blast: Boolean = entity.goesOff): Blame {
    val who = attackerOf(entity)
    val cause = when {
        blast -> CauseKind.EXPLOSION
        entity is Projectile -> CauseKind.PROJECTILE
        who is HolderId.Player -> CauseKind.PLAYER_ACTION
        else -> CauseKind.ENTITY_ACTION
    }
    return Blame(who, cause)
}

/**
 * Who broke [entity], a boat or a painting: [by] did, or a [blast], or else
 * a dispenser beside it.
 */
public fun RedstoneTrigger.breaker(entity: Entity, by: Entity?, blast: Boolean = by?.goesOff == true): Blame? {
    if (by != null) return blowOf(by, blast).fatal
    recentExplosionNear(entity.origin)?.let { return Blame(it, CauseKind.EXPLOSION) }
    if (blast) return Blame(null, CauseKind.EXPLOSION)
    return recentDispenseNear(entity.origin)?.takeIf { entity is BlockAttachedEntity }?.let { Blame(it, CauseKind.DISPENSER) }
}

/**
 * Who hurts [victim] with [source], and how. An explosion that nothing set
 * off is [blaster]'s.
 */
public fun RedstoneTrigger.damageBlame(victim: Entity, source: DamageSource, blaster: HolderId? = null): Blame {
    val level = victim.level() as ServerLevel
    val blast = source.`is`(DamageTypeTags.IS_EXPLOSION)
    source.directEntity?.let { return blowOf(it, blast) }
    if (blast) {
        val touched = source.sourcePositionRaw()?.let { TouchCell.touched(GameSpot(level, BlockPos.containing(it))) }
        return Blame(blaster ?: touched?.let(HolderId::Player) ?: recentExplosionNear(victim.origin), CauseKind.EXPLOSION)
    }
    CommandRun.current?.let { return Blame(it.who, it.cause) }
    // Nobody hits it, so whoever touched a block around it right before is the only one there is
    val who = TouchCell.hurt(
        entity = victim.uuid,
        feet = GameSpot(level, victim.blockPosition()),
        kind = if (source.`is`(DamageTypeTags.IS_FIRE)) "burn" else source.msgId,
    )
    return Blame(who?.let(HolderId::Player), causeOr(who, CauseKind.NATURAL))
}

private val Entity.goesOff: Boolean
    get() = this is PrimedTnt || this is MinecartTNT || this is AbstractHurtingProjectile || this is Creeper ||
            this is EndCrystal || this is Ghast
