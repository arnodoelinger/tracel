package com.tracel.platform.game.blame

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.blame.CrackCell
import com.tracel.platform.common.capture.blame.FireCell
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.LiveSpot
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.game.origin
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LightningBolt
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile
import net.minecraft.world.phys.Vec3
import com.tracel.engine.model.world.BlockPos as Cell

/**
 * The fire at [source] burns what is on this spot, or goes over to it if it is empty.
 * It stays the fire of whoever lit it.
 */
public fun GameSpot.burned(source: Cell?): Reason {
    val by = FireCell.at(source) ?: FireCell.at(at)
    val natural = FireCell.originAt(source) ?: FireCell.originAt(at) ?: CauseKind.FIRE
    if (by == null) FireCell.litBy(at, natural)
    else {
        FireCell.lit(at, by)
        if (!isEmpty) TouchCell.remember(by, this)
    }
    return Reason.of(if (isEmpty) ActionKind.BLOCK_PLACE else ActionKind.BLOCK_BREAK, by, natural)
}

/**
 * Lava at [source] set fire to this spot.
 */
public fun LiveSpot.litByLava(source: LiveSpot): Reason =
    Reason.of(ActionKind.BLOCK_PLACE, FluidCell.ownerOf(source), CauseKind.FIRE).also(::catches)

/**
 * This spot is on fire for this [reason], and so is all that catches from it.
 */
public fun LiveSpot.catches(reason: Reason) {
    val by = reason.by
    if (by is HolderId.Player) FireCell.lit(at, by.uuid)
    else if (reason.cause != CauseKind.NATURAL && (reason.cause.isNatural || reason.cause == CauseKind.EXPLOSION)) {
        FireCell.litBy(at, reason.cause)
    }
}

/**
 * Brittle ice cracks or breaks here.
 */
public fun LiveSpot.cracked(): Reason = Reason.of(ActionKind.BLOCK_CHANGE, CrackCell.behind(this))

/**
 * A fluid flows here from [source], or rises and falls where it is.
 */
public fun LiveSpot.flowed(source: LiveSpot): Reason {
    val by = if (source.at == at) FluidCell.levelChanged(this) else FluidCell.flowed(source, at)
    return Reason.of(ActionKind.BLOCK_CHANGE, by, CauseKind.FLUID)
}

/**
 * Two fluids met here and set.
 */
public fun LiveSpot.hardened(): Reason = Reason.of(ActionKind.BLOCK_CHANGE, FluidCell.mixedBy(this))

/**
 * The coral here died without water.
 */
public fun LiveSpot.dried(): Reason = Reason.of(ActionKind.BLOCK_CHANGE, FluidCell.driedBy(this))

/**
 * The block here comes loose and starts to fall.
 */
public fun LiveSpot.loosened(): Reason = Reason.of(ActionKind.BLOCK_CHANGE, TouchCell.causeOf(this))

/**
 * [entity] changes a block, or sets it on fire if it is [lit]: it lands there, hits it, eats it.
 */
public fun changedBy(entity: Entity, lit: Boolean = false): Reason {
    val action = if (lit) ActionKind.BLOCK_PLACE else ActionKind.BLOCK_CHANGE
    return when (entity) {
        is ServerPlayer -> Reason.byPlayer(entity.uuid, action)
        is FallingBlockEntity -> Reason.of(action, TouchCell.dropperOf(entity.uuid)).also { TouchCell.landed(entity.uuid) }
        is LightningBolt -> Reason.of(action, entity.cause?.uuid, CauseKind.LIGHTNING)
        is Projectile -> {
            val by = when (val owner = entity.owner) {
                is ServerPlayer -> HolderId.Player(owner.uuid)
                else -> HolderId.Entity((owner ?: entity).uuid)
            }
            val cause = when {
                lit && entity is AbstractHurtingProjectile -> CauseKind.EXPLOSION
                by is HolderId.Player -> CauseKind.PROJECTILE
                else -> CauseKind.ENTITY_ACTION
            }
            Reason(action, cause, by)
        }

        else -> Reason(action, CauseKind.ENTITY_ACTION, HolderId.Entity(entity.uuid))
    }
}

/**
 * Who is behind an explosion [from] this point: whoever set [source] off, or touched
 * the block that blew up. They are remembered for what follows, if it [breaks] anything.
 */
public fun RedstoneTrigger.blaster(level: ServerLevel, from: Vec3, source: Entity?, breaks: Boolean = true): HolderId? {
    val by = if (source != null) explosionActor(source) ?: (source as? LivingEntity)?.let { HolderId.Entity(it.uuid) }
    else GameSpot(level, BlockPos.containing(from)).let { spot ->
        TouchCell.touched(spot)?.let(HolderId::Player) ?: SignalCell.at(spot.at)?.by
    }
    if (breaks && by != null) recordExplosion(level.origin(from), by)
    return by
}
