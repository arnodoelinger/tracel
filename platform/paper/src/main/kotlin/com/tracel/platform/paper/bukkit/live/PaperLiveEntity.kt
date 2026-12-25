package com.tracel.platform.paper.bukkit.live

import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.platform.common.rollback.items.JoinedSlots
import com.tracel.platform.common.rollback.items.Slots
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.paper.bukkit.bridge.entity.applyLeash
import com.tracel.platform.paper.bukkit.bridge.entity.applyVehicle
import com.tracel.platform.paper.bukkit.bridge.entity.leashedTo
import com.tracel.platform.paper.bukkit.bridge.entity.toShape
import com.tracel.platform.paper.bukkit.bridge.entity.unleash
import com.tracel.platform.paper.bukkit.bridge.entity.unleashHeld
import com.tracel.platform.paper.bukkit.item.transientInputSlots
import com.tracel.platform.paper.bukkit.ledger.entity.cargoStacks
import com.tracel.platform.paper.bukkit.ledger.entity.emptyCargo
import com.tracel.platform.paper.bukkit.ledger.entity.resyncCargoViewers
import com.tracel.platform.paper.bukkit.world.toPlace
import com.tracel.platform.paper.cartridges.entity.MOUNT_STORAGE_FROM
import com.tracel.platform.paper.listener.world.kind
import kotlinx.coroutines.future.await
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.AbstractHorse
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.ChestedHorse
import org.bukkit.entity.Entity
import org.bukkit.entity.ExperienceOrb
import org.bukkit.entity.FallingBlock
import org.bukkit.entity.Hanging
import org.bukkit.entity.Item
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.LeashHitch
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.plugin.Plugin
import java.util.UUID

/**
 * A `Bukkit` entity for a restore.
 */
internal open class PaperLiveEntity(private val entity: Entity, private val plugin: Plugin) : LiveEntity {
    private var strapped = false
    override val id: UUID get() = entity.uniqueId
    override val type: EntityTypeKey get() = entity.type.kind()
    override val place: Place get() = checkNotNull(entity.location.toPlace())
    override val box: Box get() = entity.boundingBox.box
    override val shape: EntityShape get() = entity.toShape()
    override val hangs: Boolean get() = entity is Hanging && entity !is LeashHitch
    override val isHere: Boolean get() = entity.isValid
    override val isOurs: Boolean get() = Bukkit.isOwnedByCurrentRegion(entity)
    override val tiedTo: UUID? get() = entity.leashedTo()?.uniqueId

    override var pile: Stack?
        get() = (entity as? Item)?.itemStack?.stack()
        set(stack) {
            (entity as Item).itemStack = stack.bukkit
        }

    override var points: Long?
        get() = (entity as? ExperienceOrb)?.experience?.toLong()
        set(points) {
            (entity as ExperienceOrb).experience = checkNotNull(points).toInt()
        }

    override val slots: Slots?
        get() = when (entity) {
            is Player -> PocketSlots(entity)
            is ItemFrame -> FrameSlots(entity)
            is ArmorStand -> WornSlots(entity)
            is AbstractHorse -> MountSlots(entity)
            is Mob if entity is InventoryHolder -> JoinedSlots(HeldSlots(entity.inventory), WornSlots(entity))
            is InventoryHolder -> HeldSlots(entity.inventory)
            is Mob -> WornSlots(entity)
            else -> null
        }

    override var hasChest: Boolean?
        get() = (entity as? ChestedHorse)?.isCarryingChest
        set(chest) {
            (entity as ChestedHorse).isCarryingChest = checkNotNull(chest)
            strapped = true
        }

    override val chestSize: Int
        get() = if (hasChest == true) (entity as ChestedHorse).inventory.size - MOUNT_STORAGE_FROM else 0

    override fun showSlots() {
        if (entity is ArmorStand || entity is ItemFrame || strapped) entity.resyncCargoViewers(plugin)
        strapped = false
    }

    override fun carried(): List<Stack> = entity.cargoStacks().map(::PaperStack)

    override fun strip() = entity.emptyCargo()

    override fun remove() {
        if (entity is FallingBlock) {
            entity.dropItem = false
            entity.cancelDrop = true
        }
        entity.unleash()
        if (entity is LeashHitch) entity.unleashHeld()
        entity.remove()
    }

    override fun tie(holder: UUID?): Boolean = entity.applyLeash(holder)
    override fun seat(vehicle: UUID?): Boolean = entity.applyVehicle(vehicle)

    override fun later(ticks: Long, work: () -> Unit) {
        entity.scheduler.runDelayed(plugin, { work() }, null, ticks)
    }
}

/**
 * Somebody online, for a restore.
 */
internal class PaperLivePlayer(private val player: Player, private val plugin: Plugin) : PaperLiveEntity(player, plugin), LivePlayer {
    override val world: LiveWorld get() = PaperLiveWorld(player.world, plugin)
    override val stash: Slots get() = HeldSlots(player.enderChest)
    override val hands: List<Slots>
        get() {
            val top = player.openInventory.topInventory
            val inputs = if (top is CraftingInventory) 1..top.matrix.size else top.transientInputSlots()
            return listOfNotNull(CursorSlots(player), inputs?.let { MenuSlots(top, it) })
        }
    override val isDead: Boolean get() = player.isDead
    override val isAway: Boolean get() = player.isDead || player.gameMode == GameMode.SPECTATOR
    override val isFlying: Boolean get() = player.isFlying || player.isGliding
    override val fallDistance: Double get() = player.fallDistance.toDouble()

    override fun showSlots() = Unit

    override fun carried(): List<Stack> =
        (listOfNotNull(slots) + hands).flatMap { held -> (0..<held.size).mapNotNull(held::get) }

    override fun addExperience(points: Long): Long {
        if (points > 0L) {
            player.giveExp(points.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), false)
            return 0L
        }
        val have = player.calculateTotalExperiencePoints().toLong()
        val taken = minOf(have, -points)
        if (taken > 0L) player.setExperienceLevelAndProgress((have - taken).toInt())
        return -points - taken
    }

    override suspend fun move(x: Double, y: Double, z: Double) {
        val here = player.location
        val there = Location(here.world, x, y, z, here.yaw, here.pitch)
        if (!player.teleportAsync(there, PlayerTeleportEvent.TeleportCause.PLUGIN).await()) return
        player.fallDistance = 0f
        player.fireTicks = 0
    }

    override fun save() = player.saveData()
}
