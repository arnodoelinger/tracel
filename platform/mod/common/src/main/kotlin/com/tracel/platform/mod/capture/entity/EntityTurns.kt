package com.tracel.platform.mod.capture.entity

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.EntityKinds
import com.tracel.platform.common.capture.RemovalKind
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.game.blame.cell
import com.tracel.platform.game.blame.signalledBy
import com.tracel.platform.game.capture.EntityCapture
import com.tracel.platform.game.entity.isScenery
import com.tracel.platform.game.entity.kind
import com.tracel.platform.game.entity.logsWorldShape
import com.tracel.platform.mod.loader.LOADER
import com.tracel.platform.mod.mixin.access.ArrowAccess
import com.tracel.platform.mod.server.block.BlockSpot
import com.tracel.platform.mod.watch.Act
import com.tracel.platform.mod.watch.Acting
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import java.util.*

/**
 * Says who is behind the entities that come, change and go, by what the game is busy with.
 */
internal class EntityTurns(
    private val capture: EntityCapture,
    private val triggers: RedstoneTrigger,
    private val whereabouts: EntityWhereabouts,
    private val kinds: EntityKinds,
) {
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
        if (capture.restoring || !entity.logsWorldShape) return
        val scenery = entity.isScenery
        val foreign = !scenery && !isMaking && isOfAnotherMod()
        if (!scenery && !isMaking && !foreign) {
            if (Acting.acts.any { it is Act.Turning }) capture.keepQuiet(entity.uuid)
            return
        }
        val by = behind()?.who
            ?: (entity as? AbstractArrow)?.owner?.let { (it as? ServerPlayer)?.uuid?.let(HolderId::Player) }
            ?: TouchCell.sameTick(BlockSpot(entity.level() as ServerLevel, entity.blockPosition()))?.let(HolderId::Player)
            ?: (entity as? PrimedTnt)?.let { (entity.level() as ServerLevel).signalledBy(entity.blockPosition()) }
        if (by == null && !foreign && (!scenery || entity is LeashFenceKnotEntity)) return
        capture.came(entity, by)
    }

    /**
     * [entity] is about to go for this [reason].
     */
    fun going(entity: Entity, reason: Entity.RemovalReason) {
        if (reason.shouldDestroy()) capture.gone(
            entity = entity,
            kind = kindOf(entity, reason),
            otherwise = behind(),
            born = LOADER.marked(entity) == null,
        )
    }

    /**
     * [source] takes [entity] down to [health].
     */
    fun hurt(entity: LivingEntity, source: DamageSource, health: Float) =
        capture.hurt(entity, triggers.damageBlame(entity, source), health)

    /**
     * [source] hits [entity], a stand, a boat, a crystal.
     */
    fun struck(entity: Entity, source: DamageSource) = capture.struck(entity, triggers.damageBlame(entity, source))

    /**
     * [entity] is about to change, on account of whoever is behind it or of [by].
     */
    fun changing(entity: Entity, by: HolderId? = behind()?.who, cause: CauseKind? = null) =
        capture.changing(entity, by, cause)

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
