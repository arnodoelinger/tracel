package com.tracel.platform.paper.listener.world.entity

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.riding
import com.tracel.engine.model.world.entity.vehicle
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.capture.EntityWrites
import com.tracel.platform.common.capture.SpawnKind
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.DispenseCell
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.blame.causeBy
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.capture.blockPos
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.paper.bukkit.bridge.block.spot
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.bridge.entity.*
import com.tracel.platform.paper.bukkit.bridge.entity.hit
import com.tracel.platform.paper.bukkit.bridge.entity.of
import com.tracel.platform.paper.bukkit.world.at
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.entity.isBlastSource
import com.tracel.platform.paper.cartridges.entity.isScenery
import com.tracel.platform.paper.cartridges.entity.logsWorldShape
import com.tracel.platform.paper.cartridges.item.spawnsAnEntity
import com.tracel.platform.paper.cartridges.nature.isSnowMaterial
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.recentDispenseNear
import com.tracel.platform.paper.listener.support.recentExplosionNear
import io.papermc.paper.event.player.PlayerNameEntityEvent
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.*
import org.bukkit.entity.minecart.ExplosiveMinecart
import org.bukkit.event.block.Action
import org.bukkit.event.block.TNTPrimeEvent
import org.bukkit.event.entity.*
import org.bukkit.event.hanging.HangingBreakByEntityEvent
import org.bukkit.event.hanging.HangingBreakEvent
import org.bukkit.event.hanging.HangingPlaceEvent
import org.bukkit.event.player.*
import org.bukkit.event.vehicle.VehicleCreateEvent
import org.bukkit.event.vehicle.VehicleDamageEvent
import org.bukkit.event.vehicle.VehicleDestroyEvent
import org.bukkit.event.vehicle.VehicleMoveEvent
import org.bukkit.inventory.InventoryHolder
import org.bukkit.plugin.Plugin
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private val KILLED_BY_COMMAND = setOf(EntityRemoveEvent.Cause.DEATH, EntityRemoveEvent.Cause.DISCARD)

private const val RECENT_TICKS = 100L
private const val USE_TICKS = 30L
private const val USES_KEPT = 256
private const val USE_RADIUS_SQUARED = 9.0
private const val SUMMON_FRESH_TICKS = 5
private const val SPAWN_REACH = 2
private const val SWEEP_REACH = 8.0

/**
 * Entity spawn / remove.
 */
class EntityLifecycleListener(
    capture: EventCapture,
    private val plugin: Plugin,
    private val logging: LoggingSettings,
    private val redstoneTriggers: RedstoneTrigger,
    private val whereabouts: EntityWhereabouts,
    private val writes: EntityWrites,
) : TracelListener(capture) {
    private val placedBy = tickMap<UUID, Blame>(RECENT_TICKS)
    private val removedBy = tickMap<UUID, Blame>(RECENT_TICKS)
    private val travelling = tickSet<UUID>(RECENT_TICKS)
    private val touchedBy = tickMap<UUID, Blame>(RECENT_TICKS)
    private val transformedBy = tickMap<UUID, Blame>(RECENT_TICKS)
    private val uses = ConcurrentHashMap<UUID, Use>()
    private val unlogged = ConcurrentHashMap.newKeySet<String>()

    private class Use(val world: UUID, val x: Double, val y: Double, val z: Double, val at: Long)

    private data class Blame(val who: HolderId?, val cause: CauseKind? = null)

    @Observes
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || !event.hasItem()) return
        val block = event.clickedBlock?.getRelative(event.blockFace) ?: return
        val now = GameClock.now()
        if (uses.size > USES_KEPT) uses.values.removeIf { now - it.at > USE_TICKS }
        uses[event.player.uniqueId] = Use(block.world.uid, block.x + 0.5, block.y + 0.5, block.z + 0.5, now)
    }

    @Observes
    fun onPlace(event: EntityPlaceEvent) {
        val by = event.player?.let { HolderId.Player(it.uniqueId) }
        if (by != null) placedBy.put(event.entity.uniqueId, Blame(by))
        appeared(event.entity, by)
    }

    @Observes
    fun onVehicleCreate(event: VehicleCreateEvent) {
        val vehicle = event.vehicle
        if (vehicle.ticksLived > 0) return
        val by = placedBy[vehicle.uniqueId]?.who ?: CommandRun.current?.who
        appeared(vehicle, by)
    }

    @Observes
    fun onHangingPlace(event: HangingPlaceEvent) {
        val player = event.player ?: return
        val by = HolderId.Player(player.uniqueId)
        placedBy.put(event.entity.uniqueId, Blame(by))
        appeared(event.entity, by)
    }

    @Observes
    fun onSpawn(event: EntitySpawnEvent) {
        val entity = event.entity
        if (entity !is Item && entity !is Player && entity !is FallingBlock && !entity.logsWorldShape()) noteUnlogged(entity)
        if (runCatching { entity.entitySpawnReason }.getOrNull() == CreatureSpawnEvent.SpawnReason.COMMAND ||
            (event as? CreatureSpawnEvent)?.spawnReason == CreatureSpawnEvent.SpawnReason.COMMAND
        ) {
            CommandRun.current?.who?.let { entity.madeBy = it }
        }
        if (!entity.logsWorldShape()) return
        if (restoring) return
        if (writes.hasCome(entity.uniqueId)) return
        if (entity.ticksLived > 0) return
        val reason = (event as? CreatureSpawnEvent)?.spawnReason ?: runCatching { entity.entitySpawnReason }.getOrNull()
        val transformed = transformedBy.remove(entity.uniqueId)
        val dispensed = DispenseCell.at(entity.toBlockPos())?.takeIf {
            reason == CreatureSpawnEvent.SpawnReason.DISPENSE_EGG || entity.isScenery() && !entity.isPutByHand()
        }
        if (dispensed != null) {
            entity.madeBy = dispensed
            writes.write(
                entity = entity.uniqueId,
                shape = entity.toShape(),
                at = entity.toBlockPos(),
                by = dispensed,
                gone = false,
            )
            return
        }
        if (!entity.isScenery() && transformed == null && reason.kind() == SpawnKind.WORLD) return
        val uuid = entity.uniqueId
        val loc = entity.location.clone()
        val at = entity.toBlockPos()
        val spawned = entity.toShape()
        if (transformed != null || reason.kind() == SpawnKind.IMMEDIATE) {
            val by = transformed?.who
                ?: placedBy.remove(uuid)?.who
                ?: CommandRun.current?.who
                ?: TouchCell.sameTick(loc.block.spot())?.let(HolderId::Player)
                ?: usedNear(loc)
            entity.madeBy = by
            if (reason.isBuilt()) usedUp(loc, by)
            writes.write(
                entity = uuid,
                shape = spawned,
                at = at,
                by = by,
                gone = false,
            )
            return
        }
        val touched = ((entity as? AbstractArrow)?.shooter as? Player)?.uniqueId?.let(HolderId::Player)
            ?: TouchCell.sameTick(loc.block.spot())?.let(HolderId::Player)
        if (entity is TNTPrimed) entity.madeBy = touched
        val commander = CommandRun.current?.who
        later(loc, ticks = 2L) {
            val placed = placedBy.remove(uuid)
            if (writes.hasCome(uuid)) return@later
            val by = placed?.who
                ?: commander
                ?: touched
                ?: usedNear(loc)
            if (by == null && entity is LeashHitch) return@later
            writes.write(
                entity = uuid,
                shape = spawned,
                at = at,
                by = by,
                gone = false,
            )
        }
    }

    @Observes(ignoreCancelled = false)
    fun onAddToWorld(event: EntityAddToWorldEvent) {
        val entity = event.entity
        if (!entity.isScenery()) return
        whereabouts.remember(entity)
    }

    @Observes
    fun onVehicleMove(event: VehicleMoveEvent) {
        val from = event.from
        val to = event.to
        if (from.chunk.x == to.chunk.x && from.chunk.z == to.chunk.z && from.world == to.world) return
        whereabouts.remember(event.vehicle)
    }

    @Observes
    fun onExplosionDamage(event: EntityDamageByEntityEvent) {
        val cause = event.cause
        if (cause != EntityDamageEvent.DamageCause.ENTITY_EXPLOSION &&
            cause != EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
        ) {
            return
        }
        val victim = event.entity
        if (!victim.logsWorldShape()) return
        val who = redstoneTriggers.explosionActor(event.damager)
            ?: redstoneTriggers.recentExplosionNear(victim.location)
        removedBy.put(victim.uniqueId, Blame(who, CauseKind.EXPLOSION))
    }

    @Observes
    fun onVehicleDamaged(event: VehicleDamageEvent) {
        if (restoring) return
        val attacker = event.attacker ?: return
        val shooter = ((attacker as? Projectile)?.shooter as? Player)?.let { HolderId.Player(it.uniqueId) }
        val who = (attacker as? Player)?.let { HolderId.Player(it.uniqueId) } ?: shooter ?: return
        HitActor.hit(event.vehicle, who, projectile = shooter != null)
    }

    @Observes
    fun onDamaged(event: EntityDamageEvent) {
        if (restoring) return
        val entity = event.entity
        if (entity is ItemFrame) {
            hitBy(entity, redstoneTriggers.damageBlame(event))
            return
        }
        if (entity is ArmorStand || entity is EnderCrystal || entity is ExplosiveMinecart) {
            val hit = redstoneTriggers.damageBlame(event)
            val who = hit.who
            if (who != null) {
                hitBy(entity, hit)
                if (entity.logsWorldShape() && removedBy[entity.uniqueId]?.who == null) removedBy.put(
                    entity.uniqueId,
                    Blame(who, hit.cause.takeIf { it == CauseKind.PROJECTILE })
                )
            }
            if (entity !is ArmorStand) return
        }
        if (entity.isScenery() && entity !is LivingEntity) {
            hitBy(entity, redstoneTriggers.damageBlame(event))
            return
        }
        if (entity !is LivingEntity || entity is Player) return
        if (!entity.logsWorldShape()) return
        if (writes.hasGone(entity.uniqueId)) return
        val blame = redstoneTriggers.damageBlame(event)
        if (entity.health - event.finalDamage > 0.0) {
            if (logging.at(entity.world).entityDamage) reshaped(entity, blame.who, blame.cause)
            return
        }
        writes.dying(entity.uniqueId, entity::toShape)
        if (blame.who == null || removedBy[entity.uniqueId]?.who != null) return
        removedBy.put(
            entity.uniqueId,
            Blame(blame.who, blame.cause.takeIf { it == CauseKind.EXPLOSION || it == CauseKind.PROJECTILE }),
        )
    }

    @Observes(ignoreCancelled = false)
    fun onPlayerAttack(event: PrePlayerAttackEntityEvent) {
        if (restoring) return
        val entity = event.attacked
        if (entity.isScenery()) HitActor.hit(entity, HolderId.Player(event.player.uniqueId))
    }

    @Observes
    fun onTame(event: EntityTameEvent) {
        val owner = (event.owner as? Player)?.let { HolderId.Player(it.uniqueId) }
        reshaped(event.entity, owner)
    }

    @Observes
    fun onBreed(event: EntityBreedEvent) {
        val breeder = event.breeder as? Player ?: return
        placedBy.put(event.entity.uniqueId, Blame(HolderId.Player(breeder.uniqueId)))
    }

    @Observes
    fun onSpawnItemUsed(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        val block = event.clickedBlock ?: return
        if (event.item?.type?.spawnsAnEntity() != true) return
        val player = event.player
        TouchCell.rememberAround(player.uniqueId, block.spot(), SPAWN_REACH)
        sweepForFreshSpawns(player, HolderId.Player(player.uniqueId))
    }

    @Observes
    fun onShear(event: PlayerShearEntityEvent) {
        touchedBy.put(event.entity.uniqueId, Blame(HolderId.Player(event.player.uniqueId)))
    }

    @Observes
    fun onTransform(event: EntityTransformEvent) {
        val entity = event.entity
        val who = (entity as? ZombieVillager)?.conversionPlayer?.let { HolderId.Player(it.uniqueId) }
            ?: touchedBy.remove(entity.uniqueId)?.who
            ?: entity.madeBy
        if (who == null) {
            for (result in event.transformedEntities) writes.keepQuiet(result.uniqueId)
            return
        }
        val blame = Blame(who)
        removedBy.put(entity.uniqueId, blame)
        for (result in event.transformedEntities) transformedBy.put(result.uniqueId, blame)
    }

    @Observes
    fun onDeath(event: EntityDeathEvent) {
        val entity = event.entity
        if (!entity.logsWorldShape()) return
        if (entity is ArmorStand) return standFell(entity, event.damageSource)
        val killer = entity.killer
        if (killer != null) {
            val shot = (entity.lastDamageCause as? EntityDamageByEntityEvent)?.damager is Projectile
            removedBy.put(
                entity.uniqueId,
                Blame(HolderId.Player(killer.uniqueId), CauseKind.PROJECTILE.takeIf { shot }),
            )
            return
        }
        if (!entity.diedInAnExplosion()) return
        val known = removedBy[entity.uniqueId]
        if (known?.who != null) return
        removedBy.put(
            entity.uniqueId,
            Blame(redstoneTriggers.recentExplosionNear(entity.location), CauseKind.EXPLOSION),
        )
    }

    @Observes
    fun onVehicleDestroy(event: VehicleDestroyEvent) {
        val attacker = event.attacker
        val near = redstoneTriggers.recentExplosionNear(event.vehicle.location)
        val explosion = attacker.isBlastSource() || (attacker == null && near != null)
        val shooter = (attacker as? Projectile)?.shooter as? Player
        val who = (attacker as? Player)?.let { HolderId.Player(it.uniqueId) }
            ?: shooter?.let { HolderId.Player(it.uniqueId) }
            ?: attacker?.let { redstoneTriggers.explosionActor(it) }
            ?: near
        val cause = if (explosion) CauseKind.EXPLOSION else if (shooter != null) CauseKind.PROJECTILE else null
        if (who != null || cause != null) removedBy.put(event.vehicle.uniqueId, Blame(who, cause))
        vanished(event.vehicle, who, cause)
    }

    @Observes
    fun onHangingBreak(event: HangingBreakEvent) {
        val byEntity = (event as? HangingBreakByEntityEvent)?.remover
        val explosion = event.cause == HangingBreakEvent.RemoveCause.EXPLOSION ||
                byEntity.isBlastSource()
        val shooter = (byEntity as? Projectile)?.shooter as? Player
        val who: HolderId? = (byEntity as? Player)?.let { HolderId.Player(it.uniqueId) }
            ?: shooter?.let { HolderId.Player(it.uniqueId) }
            ?: byEntity?.let { redstoneTriggers.explosionActor(it) }
            ?: if (explosion) redstoneTriggers.recentExplosionNear(event.entity.location) else null
        val cause = if (explosion) CauseKind.EXPLOSION else if (shooter != null) CauseKind.PROJECTILE else null
        val dispensed = if (who == null && cause == null) {
            redstoneTriggers.recentDispenseNear(event.entity.location)
        } else null
        val by = who ?: dispensed
        val why = cause ?: if (dispensed != null) CauseKind.DISPENSER else null
        if (by != null || why != null) removedBy.put(event.entity.uniqueId, Blame(by, why))
        vanished(event.entity, by, why)
    }

    @Observes
    fun onArmorStand(event: PlayerArmorStandManipulateEvent) {
        reshaped(event.rightClicked, HolderId.Player(event.player.uniqueId))
    }

    @Observes
    fun onPortal(event: EntityPortalEvent) {
        if (event.to != null) travelling.mark(event.entity.uniqueId)
    }

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveEvent) {
        val entity = event.entity
        if (entity is Item || entity is Player) return
        if (entity.uniqueId in travelling) return
        if (event.cause != EntityRemoveEvent.Cause.UNLOAD && event.cause != EntityRemoveEvent.Cause.PLAYER_QUIT) {
            whereabouts.forget(entity.uniqueId)
        }
        val blame = removedBy.remove(entity.uniqueId)
            ?: CommandRun.current?.who?.takeIf { event.cause in KILLED_BY_COMMAND }?.let { Blame(it) }
            ?: HitActor.of(entity)?.takeIf { entity.isScenery() }
                ?.let { Blame(it, CauseKind.PROJECTILE.takeIf { HitActor.wasShot(entity.uniqueId) }) }
        if (!event.cause.kind().records(entity.isScenery(), blame?.who != null)) return
        if (entity is AbstractArrow && event.cause == EntityRemoveEvent.Cause.DESPAWN) return

        if (entity.isMidDetonation(event.cause)) return

        val exploded = blame?.cause == CauseKind.EXPLOSION ||
                event.cause == EntityRemoveEvent.Cause.EXPLODE
        val who = blame?.who
            ?: if (exploded) redstoneTriggers.recentExplosionNear(entity.location) else null
        val shot = !exploded && who != null && blame?.cause == CauseKind.PROJECTILE

        bornUnlogged(entity)
        if (who == null && !exploded && entity.isScenery() && event.cause == EntityRemoveEvent.Cause.DEATH) {
            removedByLateHit(entity)
            return
        }
        vanished(entity, who, if (exploded) CauseKind.EXPLOSION else if (shot) CauseKind.PROJECTILE else null)
    }

    @Observes
    fun onTntPrime(event: TNTPrimeEvent) {
        val block = event.block
        val lit = event.cause == TNTPrimeEvent.PrimeCause.REDSTONE || event.cause == TNTPrimeEvent.PrimeCause.DISPENSER
        val by = when (event.cause) {
            TNTPrimeEvent.PrimeCause.REDSTONE -> redstoneTriggers.recentPressNear(block.toBlockPos())
                ?: redstoneTriggers.pressedNow(block.toBlockPos())
                ?: TouchCell.sameTick(block.spot())?.let(HolderId::Player)
            TNTPrimeEvent.PrimeCause.DISPENSER -> DispenseCell.at(block.toBlockPos())
            else -> (event.primingEntity as? Player)?.uniqueId?.let(HolderId::Player)
        }
        if (by is HolderId.Player) TouchCell.remember(by.uuid, block.spot())
        // Everything else that lights it has an event of its own for the block
        if (lit) shape.edit(
            block = block,
            before = block.toShape(),
            after = AIR,
            cause = if (event.cause == TNTPrimeEvent.PrimeCause.DISPENSER) CauseKind.DISPENSER else causeBy(by),
            causedBy = by,
        )
    }

    @Observes
    fun onLeash(event: PlayerLeashEntityEvent) {
        val by = HolderId.Player(event.player.uniqueId)
        val holder = event.leashHolder
        if (holder is LeashHitch) placedBy.put(holder.uniqueId, Blame(by))
        reshaped(event.entity, by)
    }

    @Observes
    fun onUnleash(event: EntityUnleashEvent) {
        if (SelfManagedLink.isOurs) return
        if (event.reason == EntityUnleashEvent.UnleashReason.LEASHED_GONE) return
        reshaped(event.entity, (event as? PlayerUnleashEntityEvent)?.let { HolderId.Player(it.player.uniqueId) })
    }

    @Observes(priority = Priority.HIGHEST, ignoreCancelled = false)
    fun onUnleashDrop(event: EntityUnleashEvent) {
        if (restoring || SelfManagedLink.isOurs) event.isDropLeash = false
    }

    @Observes
    fun onMount(event: EntityMountEvent) {
        if (SelfManagedLink.isOurs) return
        reshaped(event.entity, null)
    }

    @Observes
    fun onDismount(event: EntityDismountEvent) {
        if (SelfManagedLink.isOurs || restoring || !event.entity.logsWorldShape()) return
        val now = event.entity.toShape()
        val seated = if (now.extras.vehicle != null) now else now.copy(extras = riding(now.extras, event.dismounted.uniqueId))
        reshaped(event.entity, null, was = seated)
    }

    @Observes
    fun onName(event: PlayerNameEntityEvent) {
        reshaped(event.entity, HolderId.Player(event.player.uniqueId))
    }

    @Observes
    fun onRightClickEntity(event: PlayerInteractEntityEvent) {
        val entity = event.rightClicked
        if (entity is Player) return
        if (!entity.logsWorldShape()) return
        if (entity is InventoryHolder || entity is ArmorStand) return
        reshaped(entity, HolderId.Player(event.player.uniqueId))
    }

    private fun hitBy(entity: Entity, blame: DamageBlame) {
        val who = blame.who ?: return
        HitActor.hit(entity, who, projectile = blame.cause == CauseKind.PROJECTILE)
    }

    private fun noteUnlogged(entity: Entity) {
        val by = usedNear(entity.location) ?: return
        val type = entity.type.key.toString()
        if (!unlogged.add(type)) return
        val who = (by as? HolderId.Player)?.uuid
        plugin.logger.info(
            "$type (${entity.javaClass.interfaces.firstOrNull()?.simpleName ?: entity.javaClass.simpleName}) appeared " +
                    "beside $who using an item, and is not a kind the world log keeps."
        )
    }

    private fun Entity.isPutByHand(): Boolean =
        placedBy[uniqueId] != null || TouchCell.sameTick(location.block.spot()) != null || usedNear(location) != null

    // The blocks a golem or a wither is built of go without an event
    private fun usedUp(at: Location, by: HolderId?) {
        val built = ArrayList<Pair<Block, BlockShape>>()
        for (x in -1..1) for (y in -1..2) for (z in -1..1) {
            val block = at.block.getRelative(x, y, z)
            if (!block.type.isAir) built += block to block.toShape()
        }
        val millis = System.currentTimeMillis()
        later(at) {
            shape.edits(
                action = ActionKind.BLOCK_CHANGE,
                cause = causeBy(by),
                causedBy = by,
                world = WorldId(at.world.uid),
                edits = built.mapNotNull { [block, was] ->
                    // A snow golem leaves its trail there at once, and that is logged by itself
                    val now = block.toShape()
                    if (now == was) null
                    else BlockEdit(block.toBlockPos(), was, if (isSnowMaterial(block.type)) AIR else now)
                },
                epochMillis = millis,
            )
        }
    }

    private fun usedNear(at: Location): HolderId? {
        val world = at.world?.uid ?: return null
        val now = GameClock.now()
        return uses.entries
            .filter { [_, use] -> use.world == world && now - use.at <= USE_TICKS }
            .map { [player, use] ->
                val dx = use.x - at.x
                val dy = use.y - at.y
                val dz = use.z - at.z
                player to dx * dx + dy * dy + dz * dz
            }
            .filter { [_, distance] -> distance <= USE_RADIUS_SQUARED }
            .minByOrNull { [_, distance] -> distance }
            ?.let { [player, _] -> HolderId.Player(player) }
    }

    private fun sweepForFreshSpawns(player: Player, by: HolderId) {
        later(player, ticks = 1L) {
            for (nearby in player.getNearbyEntities(SWEEP_REACH, SWEEP_REACH, SWEEP_REACH)) {
                if (writes.hasCome(nearby.uniqueId)) continue
                if (!nearby.logsWorldShape()) continue

                // Age guard
                if (runCatching { nearby.ticksLived }.getOrDefault(Int.MAX_VALUE) > SUMMON_FRESH_TICKS) continue
                appeared(nearby, by)
            }
        }
    }

    private fun standFell(stand: ArmorStand, by: DamageSource) {
        val blast = by.damageType == DamageType.EXPLOSION || by.damageType == DamageType.PLAYER_EXPLOSION
        val blame = removedBy.remove(stand.uniqueId)
        val who = blame?.who
            ?: (by.causingEntity as? Player)?.let { HolderId.Player(it.uniqueId) }
            ?: by.directEntity?.takeIf { blast }?.let { redstoneTriggers.explosionActor(it) }
            ?: CommandRun.current?.who
            ?: HitActor.of(stand)
            ?: if (blast) redstoneTriggers.recentExplosionNear(stand.location) else null
        val shot = who != null && (blame?.cause == CauseKind.PROJECTILE || HitActor.wasShot(stand.uniqueId))
        bornUnlogged(stand)
        vanished(stand, who, if (blast) CauseKind.EXPLOSION else if (shot) CauseKind.PROJECTILE else null)
    }

    private fun removedByLateHit(entity: Entity) {
        if (restoring || writes.hasGone(entity.uniqueId)) return
        val uuid = entity.uniqueId
        val living = writes.lastSeen(uuid)
        val looks = living ?: entity.toShape()
        val at = living?.blockPos(WorldId(entity.world.uid)) ?: entity.toBlockPos()
        later(entity.location) {
            writes.write(
                entity = uuid,
                shape = looks,
                at = at,
                by = HitActor.of(uuid),
                gone = true,
                cause = CauseKind.PROJECTILE.takeIf { HitActor.wasShot(uuid) },
            )
            HitActor.forget(uuid)
        }
    }

    private fun bornUnlogged(entity: Entity) {
        if (entity.isScenery() || !entity.logsWorldShape()) return
        val reason = runCatching { entity.entitySpawnReason }.getOrNull()
        if (reason.kind() != SpawnKind.WORLD) return
        val lived = runCatching { entity.ticksLived }.getOrDefault(0).toLong()
        writes.bornUnlogged(entity.uniqueId, WorldId(entity.world.uid), lived, entity::toShape)
    }

    private fun reshaped(
        entity: Entity,
        by: HolderId?,
        why: CauseKind? = null,
        was: EntityShape? = null,
    ) {
        if (restoring) return
        if (!entity.logsWorldShape()) return
        val changed = writes.changing(
            entity = entity.uniqueId,
            before = was ?: entity.toShape(),
            at = entity.toBlockPos(),
            by = by,
            cause = why ?: causeOr(by, CauseKind.NATURAL),
        )
        later(entity) { changed(entity::toShape) }
    }

    private fun appeared(entity: Entity, by: HolderId?) {
        if (!isNews(entity) || writes.hasCome(entity.uniqueId)) return
        entity.madeBy = by
        writes.write(
            entity = entity.uniqueId,
            shape = entity.toShape(),
            at = entity.toBlockPos(),
            by = by,
            gone = false,
        )
    }

    private fun vanished(entity: Entity, by: HolderId?, cause: CauseKind?) {
        if (!isNews(entity) || writes.hasGone(entity.uniqueId)) return
        val living = writes.lastSeen(entity.uniqueId)
        writes.write(
            entity = entity.uniqueId,
            shape = living ?: entity.toShape(),
            at = living?.blockPos(WorldId(entity.world.uid)) ?: entity.toBlockPos(),
            by = by,
            gone = true,
            cause = cause,
        )
    }

    private fun isNews(entity: Entity) = !restoring && entity !is Item && entity !is Player && entity.logsWorldShape()
}
