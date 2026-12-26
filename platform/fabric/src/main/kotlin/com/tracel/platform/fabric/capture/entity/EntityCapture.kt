package com.tracel.platform.fabric.capture.entity

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.capture.EntityKinds
import com.tracel.platform.common.capture.EntityWrites
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.RemovalKind
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.capture.blockPos
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.fabric.capture.Act
import com.tracel.platform.fabric.capture.Acting
import com.tracel.platform.fabric.capture.block.BlockSpot
import com.tracel.platform.fabric.capture.block.cell
import com.tracel.platform.fabric.capture.block.origin
import com.tracel.platform.fabric.mixin.access.ArrowAccess
import com.tracel.platform.fabric.server.worldId
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.decoration.BlockAttachedEntity
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import java.util.*

private const val RECENT_TICKS = 100L
private const val CHANGING_TICKS = 5L

/**
 * Takes entities that come, change and go to history.
 */
internal class EntityCapture(
    private val writes: EntityWrites,
    private val logging: (WorldId) -> LoggingSettings,
    private val pending: PendingCaptures,
    private val triggers: RedstoneTrigger,
    private val whereabouts: EntityWhereabouts,
    private val kinds: EntityKinds,
) {
    private val killers = tickMap<UUID, Blame>(RECENT_TICKS)
    private val changing = tickSet<UUID>(CHANGING_TICKS)

    /**
     * [entity] is in the world now, new or loaded with its chunk.
     */
    fun appeared(entity: Entity) {
        if (entity is Player || entity is ItemEntity) return
        kinds.appeared(entity.uuid, entity.type.kind)
        if (entity.isScenery) whereabouts.remember(entity.uuid, HolderId.Block(entity.cell))
    }

    /**
     * [entity] is out of the world, for good or with its chunk.
     */
    fun left(entity: Entity) = kinds.left(entity.uuid)

    /**
     * [entity] was not there a moment ago.
     */
    fun came(entity: Entity) {
        if (writes.restoring || !entity.logsWorldShape) return
        val scenery = entity.isScenery
        val foreign = !scenery && !isMaking && isOfAnotherMod()
        if (!scenery && !isMaking && !foreign) {
            if (Acting.acts.any { it is Act.Turning }) writes.keepQuiet(entity.uuid)
            return
        }
        val by = behind()?.who
            ?: (entity as? AbstractArrow)?.owner?.let { (it as? ServerPlayer)?.uuid?.let(HolderId::Player) }
            ?: TouchCell.sameTick(BlockSpot(entity.serverLevel, entity.blockPosition()))?.let(HolderId::Player)
        if (by == null && !foreign && (!scenery || entity is LeashFenceKnotEntity)) return
        entity.madeBy = by
        writes.write(
            entity = entity.uuid,
            shape = entity.toShape(),
            at = entity.cell,
            by = by,
            gone = false,
        )
    }

    /**
     * [entity] is about to go for this [reason].
     */
    fun going(entity: Entity, reason: Entity.RemovalReason) {
        if (writes.restoring || !reason.shouldDestroy() || !entity.logsWorldShape) return
        // They go with the blast that says it all
        if (entity is PrimedTnt) return
        val blame = killers.remove(entity.uuid)
            ?: behind()
            ?: HitActor.of(entity.uuid)?.takeIf { entity.isScenery }
                ?.let { Blame(it, CauseKind.PROJECTILE.takeIf { HitActor.wasShot(entity.uuid) }) }
            ?: triggers.recentDispenseNear(entity.origin)?.takeIf { entity is BlockAttachedEntity }
                ?.let { Blame(it, CauseKind.DISPENSER) }
        if (!kindOf(entity, reason).records(entity.isScenery, blame?.who != null)) return
        whereabouts.forget(entity.uuid)
        if (!entity.isScenery && !entity.isKnown) {
            writes.bornUnlogged(entity.uuid, entity.serverLevel.worldId, entity.tickCount.toLong(), entity::toShape)
        }
        val living = writes.lastSeen(entity.uuid)
        writes.write(
            entity = entity.uuid,
            shape = living ?: entity.toShape(),
            at = living?.blockPos(entity.serverLevel.worldId) ?: entity.cell,
            by = blame?.who,
            gone = true,
            // Whoever hits a crystal sets it off
            cause = if (entity is EndCrystal && HitActor.of(entity.uuid) != null) CauseKind.EXPLOSION else blame?.cause,
        )
    }

    /**
     * [source] takes [entity] down to [health].
     */
    fun hurt(entity: LivingEntity, source: DamageSource, health: Float) {
        if (writes.restoring || !entity.logsWorldShape || writes.hasGone(entity.uuid)) return
        val blame = triggers.damageBlame(entity, source)
        if (health > 0) {
            if (logging(entity.serverLevel.worldId).entityDamage) changing(entity, blame.who, blame.cause)
            return
        }
        writes.dying(entity.uuid, entity::toShape)
        if (blame.who == null && blame.cause != CauseKind.EXPLOSION) return
        killers.put(
            entity.uuid,
            blame.copy(cause = blame.cause.takeIf { it == CauseKind.EXPLOSION || it == CauseKind.PROJECTILE }),
        )
    }

    /**
     * [source] hits [entity], a stand, a boat, a crystal: whoever did is behind its end, if this was it.
     */
    fun struck(entity: Entity, source: DamageSource) {
        if (writes.restoring || !entity.logsWorldShape) return
        val blame = triggers.damageBlame(entity, source)
        val who = blame.who ?: return
        HitActor.hit(entity, who, projectile = blame.cause == CauseKind.PROJECTILE)
        killers.put(entity.uuid, blame.copy(cause = blame.cause.takeIf { it == CauseKind.EXPLOSION || it == CauseKind.PROJECTILE }))
    }

    /**
     * [entity] is about to change, on account of whoever is behind it or of [by].
     */
    fun changing(entity: Entity, by: HolderId? = behind()?.who, cause: CauseKind? = null) {
        if (writes.restoring || !entity.logsWorldShape || entity.isRemoved) return
        val level = entity.serverLevel
        // Not in the world yet: it is still being read or made
        if (level.getEntity(entity.uuid) !== entity) return
        // A click that puts a name and a leash on is one change
        if (!changing.add(entity.uuid)) return
        val changed = writes.changing(
            entity = entity.uuid,
            before = entity.toShape(),
            at = entity.cell,
            by = by,
            cause = cause ?: causeOr(by, CauseKind.NATURAL),
        )
        val chunk = entity.chunkPosition()
        pending.later(level.worldId, chunk.x(), chunk.z()) {
            changing.remove(entity.uuid)
            changed(entity::toShape)
        }
    }

    private fun kindOf(entity: Entity, reason: Entity.RemovalReason): RemovalKind = when {
        reason == Entity.RemovalReason.KILLED -> RemovalKind.RECORD
        entity is AbstractArrow -> when {
            // Picked up, or gone after a minute in the ground
            Acting.player != null || (entity as ArrowAccess).`tracel$isInGround`() -> RemovalKind.IGNORE
            else -> RemovalKind.RECORD
        }
        entity.isScenery -> RemovalKind.RECORD
        else -> RemovalKind.BLAMED_ONLY
    }
}

private val Entity.serverLevel: ServerLevel get() = level() as ServerLevel
