package com.tracel.platform.paper.listener.world.entity

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.vehicle
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.capture.RemovalKind
import com.tracel.platform.common.capture.SpawnKind
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.game.blame.Blame
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.breaker
import com.tracel.platform.game.blame.damageBlame
import com.tracel.platform.game.blame.explosionActor
import com.tracel.platform.game.blame.madeBy
import com.tracel.platform.game.capture.EntityCapture
import com.tracel.platform.game.entity.isScenery
import com.tracel.platform.paper.capture.*
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.at
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.block.spot
import com.tracel.platform.paper.server.block.toBlockPos
import com.tracel.platform.paper.server.block.toShape
import com.tracel.platform.paper.server.entity.*
import com.tracel.platform.paper.server.handle
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.MobBucketItem
import net.minecraft.world.item.SpawnEggItem
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.entity.*
import org.bukkit.entity.Creeper
import org.bukkit.event.block.Action
import org.bukkit.event.entity.*
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.hanging.HangingBreakEvent
import org.bukkit.event.hanging.HangingPlaceEvent
import org.bukkit.event.player.*
import org.bukkit.event.vehicle.VehicleCreateEvent
import org.bukkit.event.vehicle.VehicleDestroyEvent
import org.bukkit.event.vehicle.VehicleMoveEvent
import java.util.*

private val Entity.reason: CreatureSpawnEvent.SpawnReason? get() = runCatching { entitySpawnReason }.getOrNull()
private val ItemStack.spawnsAnEntity: Boolean get() = item is SpawnEggItem || item is MobBucketItem

private val KILLED_BY_COMMAND = setOf(EntityRemoveEvent.Cause.DEATH, EntityRemoveEvent.Cause.DISCARD)

private const val RECENT_TICKS = 100L
private const val SPAWN_REACH = 2

/**
 * Entity spawn / despawn.
 */
internal class EntityLifecycleListener(
    capture: EventCapture,
    private val entities: EntityCapture,
    private val births: Births,
    private val triggers: RedstoneTrigger,
    private val whereabouts: EntityWhereabouts,
) : TracelListener(capture) {
    private val travelling = tickSet<UUID>(RECENT_TICKS)

    @Observes
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || !event.hasItem()) return
        val block = event.clickedBlock ?: return
        births.used(event.player, block.getRelative(event.blockFace))
        if (event.item?.handle?.spawnsAnEntity != true) return
        TouchCell.rememberAround(event.player.uniqueId, block.spot(), SPAWN_REACH)
        births.lookAround(event.player)
    }

    @Observes
    fun onPlace(event: EntityPlaceEvent) = births.placed(event.entity, event.player)

    @Observes
    fun onHangingPlace(event: HangingPlaceEvent) = births.placed(event.entity, event.player)

    @Observes
    fun onBreed(event: EntityBreedEvent) {
        births.expect(event.entity, event.breeder as? Player ?: return)
    }

    @Observes
    fun onVehicleCreate(event: VehicleCreateEvent) {
        val _ = births.spawned(event.vehicle, CreatureSpawnEvent.SpawnReason.DEFAULT)
    }

    @Observes
    fun onSpawn(event: EntitySpawnEvent) {
        val entity = event.entity
        val reason = (event as? CreatureSpawnEvent)?.spawnReason ?: entity.reason
        if (reason == CreatureSpawnEvent.SpawnReason.COMMAND) CommandRun.current?.who?.let { entity.handle.madeBy = it }
        val by = births.spawned(entity, reason)
        if (reason.isBuilt() && !restoring) usedUp(entity.location.block, by)
    }

    @Observes
    fun onTransform(event: EntityTransformEvent) {
        val healer = (event.entity as? ZombieVillager)?.conversionPlayer?.let { HolderId.Player(it.uniqueId) }
        births.turned(event.entity, event.transformedEntities, healer)
    }

    @Observes(ignoreCancelled = false)
    fun onAddToWorld(event: EntityAddToWorldEvent) {
        if (event.entity.handle.isScenery) whereabouts.remember(event.entity)
    }

    @Observes
    fun onVehicleMove(event: VehicleMoveEvent) {
        val from = event.from
        val to = event.to
        if (from.chunk.x == to.chunk.x && from.chunk.z == to.chunk.z && from.world == to.world) return
        whereabouts.remember(event.vehicle)
    }

    @Observes
    fun onPortal(event: EntityPortalEvent) {
        if (event.to != null) travelling.mark(event.entity.uniqueId)
    }

    @Observes
    fun onDeath(event: EntityDeathEvent) {
        val stand = event.entity as? ArmorStand ?: return
        val fallen = stand.handle
        entities.gone(fallen, RemovalKind.RECORD, triggers.damageBlame(fallen, event.damageSource.handle))
    }

    @Observes
    fun onVehicleDestroy(event: VehicleDestroyEvent) = broken(event.vehicle, event.attacker)

    @Observes
    fun onHangingBreak(event: HangingBreakEvent) = broken(
        entity = event.entity,
        by = (event as? HangingBreakByEntityEvent)?.remover,
        blast = event.cause == HangingBreakEvent.RemoveCause.EXPLOSION,
    )

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveEvent) {
        val entity = event.entity
        val cause = event.cause
        if (entity is Item || entity is Player || entity.uniqueId in travelling) return
        if (cause != EntityRemoveEvent.Cause.UNLOAD && cause != EntityRemoveEvent.Cause.PLAYER_QUIT) {
            whereabouts.forget(entity.uniqueId)
        }
        if (entity is AbstractArrow && cause == EntityRemoveEvent.Cause.DESPAWN) return
        if (entity is Creeper && entity.isMidDetonation(cause)) return
        val going = entity.handle
        if (cause == EntityRemoveEvent.Cause.EXPLODE) {
            entities.doomed(going, Blame(triggers.explosionActor(going), CauseKind.EXPLOSION))
        }
        entities.gone(
            entity = going,
            kind = cause.kind(),
            otherwise = if (cause in KILLED_BY_COMMAND) CommandRun.current?.let { Blame(it.who, it.cause) } else null,
            born = entity.reason.kind() == SpawnKind.WORLD,
        )
    }

    private fun broken(entity: Entity, by: Entity?, blast: Boolean = false) {
        val going = entity.handle
        triggers.breaker(going, by?.handle, blast)?.let { entities.doomed(going, it) }
        entities.gone(going, RemovalKind.RECORD)
    }

    // The blocks a golem or a wither is built of go without an event
    private fun usedUp(at: Block, by: HolderId?) {
        val built = ArrayList<Pair<Block, BlockShape>>()
        for (x in -1..1) for (y in -1..2) for (z in -1..1) {
            val block = at.getRelative(x, y, z)
            if (!block.type.isAir) built += block to block.toShape()
        }
        val reason = Reason.of(ActionKind.BLOCK_CHANGE, by).copy(millis = System.currentTimeMillis())
        later(at.location) {
            shape.edits(reason, at.world, built.mapNotNull { [block, was] ->
                // A snow golem leaves its trail there at once, and that is logged by itself
                val now = block.toShape()
                if (now == was) null
                else BlockEdit(block.toBlockPos(), was, if (Tag.SNOW.isTagged(block.type)) AIR else now)
            })
        }
    }
}
