package com.tracel.platform.fabric.live

import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.rollback.items.JoinedSlots
import com.tracel.platform.common.rollback.items.Slots
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.fabric.capture.block.origin
import com.tracel.platform.fabric.capture.entity.kind
import com.tracel.platform.fabric.capture.entity.toShape
import com.tracel.platform.fabric.capture.items.cargo
import com.tracel.platform.fabric.capture.items.carriedSlots
import com.tracel.platform.fabric.capture.items.held
import com.tracel.platform.fabric.capture.items.takeCargo
import com.tracel.platform.fabric.mixin.access.HorseAccess
import com.tracel.platform.fabric.mixin.access.OrbAccess
import com.tracel.platform.fabric.mixin.access.PlayerListAccess
import com.tracel.platform.fabric.server.FabricTicks
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse
import net.minecraft.world.entity.animal.equine.AbstractHorse
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.HangingEntity
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity
import net.minecraft.world.entity.item.ItemEntity
import java.util.UUID
import kotlin.math.roundToLong

/**
 * An entity of the game for a restore.
 */
internal open class FabricLiveEntity(private val entity: Entity, protected val guard: SelfManagedWorldGuard) : LiveEntity {
    override val id: UUID get() = entity.uuid
    override val type: EntityTypeKey get() = entity.type.kind
    override val place: Place get() = entity.origin
    override val box: Box get() = entity.boundingBox.box
    override val shape: EntityShape get() = entity.toShape()
    override val hangs: Boolean get() = entity is HangingEntity
    override val isHere: Boolean get() = !entity.isRemoved
    override val isOurs: Boolean get() = level.server.isSameThread
    override val tiedTo: UUID? get() = (entity as? Leashable)?.leashHolder?.uuid
    protected val level: ServerLevel get() = entity.level() as ServerLevel

    override var pile: Stack?
        get() = (entity as? ItemEntity)?.item?.stack()
        set(stack) {
            (entity as ItemEntity).item = stack.native
        }

    override var points: Long?
        get() = (entity as? ExperienceOrb)?.value?.toLong()
        set(points) = (entity as OrbAccess).`tracel$value`(checkNotNull(points).toInt())

    override val slots: Slots?
        get() {
            val carried = entity.carriedSlots()
            return when (entity) {
                is ItemFrame -> FrameSlots(entity, guard)
                is ArmorStand -> WornSlots(entity, guard)
                is AbstractHorse -> MountSlots(entity, checkNotNull(carried), guard)
                is Mob if carried != null -> JoinedSlots(CargoSlots(carried, guard), WornSlots(entity, guard))
                is Mob -> WornSlots(entity, guard)
                else -> carried?.let { CargoSlots(it, guard) }
            }
        }

    override var hasChest: Boolean?
        get() = (entity as? AbstractChestedHorse)?.hasChest()
        set(chest) = guard.whileRestoring {
            (entity as AbstractChestedHorse).setChest(checkNotNull(chest))
            (entity as HorseAccess).`tracel$refit`()
        }

    override val chestSize: Int
        get() = if (hasChest == true) (entity as HorseAccess).`tracel$inventory`().containerSize else 0

    // The game shows every change by itself
    override fun showSlots() = Unit

    override fun carried(): List<Stack> = entity.cargo.map(::FabricStack)

    override fun strip() = guard.whileRestoring { val _ = entity.takeCargo() }

    override fun remove() = guard.whileRestoring {
        (entity as? Leashable)?.removeLeash()
        if (entity is LeashFenceKnotEntity) Leashable.leashableLeashedTo(entity).forEach(Leashable::removeLeash)
        entity.discard()
    }

    override fun tie(holder: UUID?): Boolean = guard.whileRestoring { entity.tieTo(holder) }
    override fun seat(vehicle: UUID?): Boolean = guard.whileRestoring { entity.seatOn(vehicle) }

    override fun later(ticks: Long, work: () -> Unit) = FabricTicks.after(ticks) { if (isHere) work() }
}

/**
 * Somebody online, for a restore.
 */
internal class FabricLivePlayer(private val player: ServerPlayer, guard: SelfManagedWorldGuard) :
    FabricLiveEntity(player, guard),
    LivePlayer {
    override val world: LiveWorld get() = FabricLiveWorld(level, guard)
    override val slots: Slots get() = PocketSlots(player, guard)
    override val stash: Slots get() = CargoSlots(player.enderChestInventory.cargo(), guard)
    override val hands: List<Slots> get() = player.menuSlots(guard)
    override val isDead: Boolean get() = player.isDeadOrDying
    override val isAway: Boolean get() = isDead || player.isSpectator
    override val isFlying: Boolean get() = player.abilities.flying || player.isFallFlying
    override val fallDistance: Double get() = player.fallDistance

    override fun carried(): List<Stack> = player.held.filter { !it.isEmpty }.map(::FabricStack)

    override fun addExperience(points: Long): Long = guard.whileRestoring {
        val change = if (points > 0L) points.coerceAtMost(Int.MAX_VALUE.toLong()) else -minOf(-points, player.allExperience)
        player.giveExperiencePoints(change.toInt())
        if (points > 0L) 0L else change - points
    }

    override suspend fun move(x: Double, y: Double, z: Double) {
        val _ = player.teleportTo(level, x, y, z, emptySet(), player.yRot, player.xRot, true)
        player.fallDistance = 0.0
        player.clearFire()
    }

    override fun save() = (level.server.playerList as PlayerListAccess).`tracel$save`(player)
}

// The game only keeps the level, and how far it is to the next one
private val ServerPlayer.allExperience: Long
    get() = (0..<experienceLevel).sumOf(::toNextLevel) + (experienceProgress * xpNeededForNextLevel).roundToLong()

private fun toNextLevel(level: Int): Long = when {
    level >= 30 -> 112L + (level - 30) * 9
    level >= 15 -> 37L + (level - 15) * 5
    else -> 7L + level * 2
}
