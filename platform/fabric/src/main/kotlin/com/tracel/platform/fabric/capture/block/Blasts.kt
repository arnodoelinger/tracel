package com.tracel.platform.fabric.capture.block

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.fabric.capture.Act
import com.tracel.platform.fabric.capture.entity.madeBy
import com.tracel.platform.fabric.server.cell
import com.tracel.platform.fabric.server.worldId
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT
import net.minecraft.world.level.Explosion
import net.minecraft.world.phys.Vec3
import com.tracel.engine.model.world.BlockPos as Cell

private const val CHAIN = 16

/**
 * The [explosion] as something the game is busy with. Whoever set it off is remembered
 * for those that follow.
 */
internal fun RedstoneTrigger.blastOf(explosion: Explosion): Act.Blast {
    val level = explosion.level()
    val source = explosion.directSourceEntity
    val from = level.origin(explosion.center())
    val by = when (source) {
        null -> BlockPos.containing(explosion.center()).let { at ->
            TouchCell.touched(BlockSpot(level, at))?.let(HolderId::Player) ?: recentPressNear(level.cell(at))
        }
        else -> explosionActor(source) ?: (source as? LivingEntity)?.let { HolderId.Entity(it.uuid) }
    }
    val harmless = explosion.blockInteraction.let { it != Explosion.BlockInteraction.DESTROY && it != Explosion.BlockInteraction.DESTROY_WITH_DECAY }
    if (!harmless && by != null) recordExplosion(from, by)
    return Act.Blast(by, harmless)
}

/**
 * Who set [entity] off, however long the chain.
 */
internal tailrec fun RedstoneTrigger.explosionActor(entity: Entity, depth: Int = 0): HolderId? {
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
    return if (depth > CHAIN) null else explosionActor(before, depth + 1)
}

/**
 * The block this entity is in.
 */
internal val Entity.cell: Cell get() = (level() as ServerLevel).cell(blockPosition())

internal val Entity.origin: Place get() = (level() as ServerLevel).origin(position())

internal fun ServerLevel.origin(at: Vec3): Place = Place(worldId, at.x, at.y, at.z)
