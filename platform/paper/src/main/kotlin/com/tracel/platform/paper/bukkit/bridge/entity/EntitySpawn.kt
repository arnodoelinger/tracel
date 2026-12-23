package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.model.world.entity.*
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.bridge.block.toBlockFace
import com.tracel.platform.paper.bukkit.entity.face
import com.tracel.platform.paper.bukkit.entity.nbt.EntityEssence
import com.tracel.platform.paper.bukkit.ledger.entity.stripCargo
import com.tracel.platform.paper.util.geometry.anchorPoint
import com.tracel.platform.paper.util.geometry.facingFromPose
import com.tracel.platform.paper.util.runtime.Tried
import com.tracel.platform.paper.util.runtime.Warnings
import org.bukkit.*
import org.bukkit.attribute.Attribute
import org.bukkit.entity.*
import org.bukkit.util.BoundingBox
import java.util.*
import java.util.logging.Logger

private val logger = Logger.getLogger("EntitySpawn")

internal const val DRIFTED = 1.0
internal const val DEAD_HEALTH = 0.0

/**
 * Puts this shape back into [world]: reuse the live hull if it is still there, else spawn.
 */
fun EntityShape.spawnInto(
    world: World,
    expected: UUID? = null,
    keepCargo: Boolean = false,
    resurrect: Boolean = true,
): Entity? {
    val hull = putHullBack(world, expected, keepCargo, resurrect) ?: return null
    hull.applyLeash(extras.leashHolder)
    hull.applyVehicle(extras.vehicle)
    return hull
}

///** True if this shape is a leash hitch. Vanilla keeps one per block and we reuse it. */
//internal fun EntityShape.isLeashKnot(): Boolean = LeashKnotAdapter.isType(type.value)

/**
 * Live entity already in the recorded block.
 *
 * UUID first, then the same type.
 */
internal fun EntityShape.sittingAt(
    world: World,
    loc: Location = Location(world, x, y, z),
    expected: UUID? = null,
): Entity? {
    val nearby = world.getNearbyEntities(BoundingBox.of(loc.block))
    if (expected != null) return nearby.firstOrNull { it.uniqueId == expected }
    val want = type.value
    return nearby.firstOrNull { it.type.key.asString() == want }
}

/**
 * Finds or creates the hull. Knots are reused per fence; a parrot is taken off a shoulder
 * before a new one is spawned. Identity is kept when `Paper` still has the UUID.
 */
private fun EntityShape.putHullBack(
    world: World,
    expected: UUID?,
    keepCargo: Boolean,
    resurrect: Boolean,
): Entity? {
    val loc = Location(world, x, y, z, yaw, pitch)
    world.getChunkAt(loc)

    val knot = if (LeashKnotAdapter.isType(type.value)) LeashKnotAdapter.at(world, loc) else null
    if (knot != null && expected != null && knot.uniqueId != expected) EntityAliases.remember(expected, knot.uniqueId)
    val self = knot
        ?: expected?.let { Bukkit.getEntity(it) }?.takeIf { it.isValid && Bukkit.isOwnedByCurrentRegion(it) }
        ?: sittingAt(world, loc, expected)
    if (self != null && (expected == null || self.uniqueId == expected || self === knot)) {
        val drifted = runCatching {
            self.world != world || self.location.distanceSquared(loc) > DRIFTED * DRIFTED
        }.getOrDefault(false)
        val seated = extras.vehicle != null && self.vehicle?.uniqueId == extras.vehicle
        if (drifted && !seated && self !is Hanging) {
            runCatching { self.teleportAsync(loc) }.orLog(Tried.LOOKS)
        }
        self.setRotation(yaw, pitch)
        if (self is Hanging) {
            self.face(yaw, pitch)
        }
        applyShapeInPlace(self, extras.opaque)
        return self
    }
    if (!resurrect) return null
    if (expected != null && type.value.endsWith("parrot")) ShoulderAdapter.takeOff(expected, loc)
    val falling = extras as? EntityExtras.Falling
    if (falling != null) return FallingBlockAdapter.spawnFromExtras(world, loc, falling, logger)

    val opaque = extras.opaque
    if (opaque != null) {
        val nbt = EntityEssence.inflate(opaque.bytes, expected, x, y, z, yaw, pitch)
        val restored = deserializeEntity(nbt, world, preserveUUID = true)
            ?: deserializeEntity(nbt, world, preserveUUID = false)
        if (restored != null && place(restored, loc)) {
            if (!keepCargo) stripCargo(restored)
            revive(restored)
            ZombieConversion.halt(restored)
            if (expected != null && restored.uniqueId != expected) warnLostIdentity(type.value, expected)
            return restored
        }
        if (restored is FallingBlock) {
            FallingBlockAdapter.spawn(world, loc, restored.blockData, logger)?.let { return it }
        }
    }
    if (opaque == null) spawnByType(world, loc)?.let {
        when {
            expected == null -> Unit

            // A knot has no cargo, only animals on it;
            // they look it up by the old ID.
            it is LeashHitch -> EntityAliases.remember(expected, it.uniqueId)
            else -> warnLostIdentity(type.value, expected)
        }
        return it
    }
    if (FallingBlockAdapter.isType(type.value)) {
        Warnings.once(logger, "falling-nbt") { "A falling block had no NBT to restore from." }
        return null
    }
    return null
}

/**
 * A recorded living hull with 0 health would spawn dead. Fill max health so it can stand.
 */
private fun revive(entity: Entity) {
    if (entity !is LivingEntity || entity.health > DEAD_HEALTH) return
    runCatching {
        entity.health = entity.getAttribute(Attribute.MAX_HEALTH)?.value ?: return@runCatching
    }.orLog(Tried.LOOKS)
}

/**
 * Once per type: we spawned a hull whose UUID is not the one the ledger has cargo for.
 */
private fun warnLostIdentity(type: String, expected: UUID) {
    Warnings.once(logger, "identity:$type") {
        "Restored a $type without its recorded UUID (for example $expected). Its cargo cannot be delivered."
    }
}

/**
 * Spawns [entity] at [loc], or at the painting / frame anchor if it is hanging.
 */
private fun place(entity: Entity, loc: Location): Boolean {
    val at = if (entity is Hanging) anchorOf(entity, loc) else loc
    val ok = entity.isInWorld || entity.spawnAt(at)
    if (!ok) return false
    runCatching { entity.setRotation(loc.yaw, loc.pitch) }.orLog(Tried.LOOKS)
    if (entity is Hanging) {
        entity.face(loc.yaw, loc.pitch)
    }
    return entity.isInWorld
}

/**
 * Block-center spawn point for a hanging, shifted for even-width paintings.
 */
private fun anchorOf(entity: Entity, loc: Location): Location {
    val art = (entity as? Painting)?.art
    val wide = runCatching { art?.blockWidth }.getOrNull() ?: 1
    val tall = runCatching { art?.blockHeight }.getOrNull() ?: 1
    val [x, y, z] = anchorPoint(loc.x, loc.y, loc.z, facingFromPose(loc.yaw, loc.pitch), wide, tall)
    return Location(loc.world, x, y, z, loc.yaw, loc.pitch)
}

/**
 * Spawn from the registry type. Hangings get facing from pose; no per-mob class list.
 */
private fun EntityShape.spawnByType(world: World, loc: Location): Entity? {
    val key = NamespacedKey.fromString(type.value) ?: return null
    val entityType = Registry.ENTITY_TYPE.get(key) ?: return null
    val cls = entityType.entityClass ?: return null
    return runCatching {
        world.spawn(loc, cls) { entity ->
            if (entity is Hanging) {
                entity.face(yaw, pitch)
            }
        }
    }.getOrElse {
        Warnings.once(logger, "spawn:$type") { "Could not restore a $type (${it.message})." }
        null
    }
}
