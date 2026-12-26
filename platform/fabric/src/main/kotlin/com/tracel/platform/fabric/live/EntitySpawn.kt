package com.tracel.platform.fabric.live

import com.mojang.serialization.Dynamic
import com.tracel.engine.model.world.entity.EntityExtras
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.opaque
import com.tracel.engine.model.world.entity.vehicle
import com.tracel.platform.common.capture.nbt.EntityEssence
import com.tracel.platform.fabric.capture.entity.kind
import com.tracel.platform.fabric.capture.items.takeCargo
import com.tracel.platform.fabric.mixin.access.ShoulderAccess
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.UUIDUtil
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.NbtUtils
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.ProblemReporter
import net.minecraft.util.datafix.DataFixers
import net.minecraft.util.datafix.fixes.References
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.decoration.HangingEntity
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.TagValueInput
import net.minecraft.world.level.storage.TagValueOutput
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.io.ByteArrayInputStream
import java.util.UUID

private const val DRIFTED = 1.0
private const val SHOULDER_REACH = 48.0

// What it carries is the ledger's, and stays as it is
private val CARGO = listOf(
    "Items", "Inventory", "Item", "ItemDropChance", "equipment", "drop_chances", "ChestedHorse",
)

// It would turn into another entity on the next tick, or be dead again
private val UNDER_WAY = listOf("DrownedConversionTime", "ConversionTime", "DeathTime", "HurtTime")

/**
 * Puts this back into [level]: the live entity takes this look if it is still there, else it is spawned.
 */
internal fun EntityShape.spawnInto(level: ServerLevel, id: UUID, keepCargo: Boolean, resurrect: Boolean): Entity? {
    val at = Vec3(x, y, z)
    val knot = level.getEntitiesOfClass(LeashFenceKnotEntity::class.java, AABB(BlockPos.containing(at)))
        .firstOrNull { it.type.kind == type }
    // The game keeps one per fence
    if (knot != null) EntityAliases.remember(id, knot.uuid)
    val self = knot ?: level.getEntity(id)?.takeIf { !it.isRemoved }
    return self?.also { settle(it, at) } ?: if (resurrect) spawned(level, id, at, keepCargo) else null
}

/**
 * Ties this to [holder], or unties it. `false` if the holder is not in the world yet.
 */
internal fun Entity.tieTo(holder: UUID?): Boolean {
    if (this !is Leashable) return holder == null
    if (holder == null) {
        if (leashHolder !is Player) removeLeash()
        return true
    }
    val wanted = EntityAliases.resolve(level() as ServerLevel, holder)
    if (leashHolder?.uuid == wanted) return true
    setLeashedTo((level() as ServerLevel).getEntity(wanted) ?: return false, true)
    return true
}

/**
 * Puts this on [mount], or gets it off. `false` if the mount is not in the world yet.
 */
internal fun Entity.seatOn(mount: UUID?): Boolean {
    if (vehicle?.uuid == mount) return true
    if (mount == null) {
        stopRiding()
        return true
    }
    val under = (level() as ServerLevel).getEntity(mount) ?: return false
    return startRiding(under, true, false)
}

/**
 * Takes [bird] off the shoulder it sits on near [at], if it does.
 */
internal fun unshoulder(level: ServerLevel, bird: UUID, at: Vec3): Boolean {
    fun CompoundTag.isBird() = read("UUID", UUIDUtil.CODEC).orElse(null) == bird
    for (player in level.players()) {
        if (player.distanceToSqr(at) > SHOULDER_REACH * SHOULDER_REACH) continue
        player as ShoulderAccess
        when {
            player.shoulderEntityLeft.isBird() -> player.`tracel$left`(CompoundTag())
            player.shoulderEntityRight.isBird() -> player.`tracel$right`(CompoundTag())
            else -> continue
        }
        return true
    }
    return false
}

internal fun Entity.reading(tag: CompoundTag): ValueInput = TagValueInput.create(ProblemReporter.DISCARDING, registryAccess(), tag)

// Whatever it carries now it keeps
private fun EntityShape.settle(live: Entity, at: Vec3) {
    val seated = extras.vehicle != null && live.vehicle?.uuid == extras.vehicle
    val written = extras.opaque?.let { tagOf(it, live.uuid) }
    if (written == null) {
        if (live !is HangingEntity && !seated && live.distanceToSqr(at) > DRIFTED * DRIFTED) live.snapTo(at, yaw, pitch)
        return
    }
    val now = live.written()
    for (key in CARGO) {
        written.remove(key)
        now.get(key)?.let { val _ = written.put(key, it) }
    }
    live.load(live.reading(written))
    if (!seated && live !is HangingEntity) live.snapTo(at, yaw, pitch)
}

private fun EntityShape.spawned(level: ServerLevel, id: UUID, at: Vec3, keepCargo: Boolean): Entity? {
    val kind = Identifier.tryParse(type.value)?.let { BuiltInRegistries.ENTITY_TYPE.getOptional(it).orElse(null) } ?: return null
    val entity = kind.create(level, EntitySpawnReason.LOAD) ?: return null
    val falling = extras as? EntityExtras.Falling
    if (falling != null) entity.becomes(BlockStates.of(falling.data.value) ?: return null)
    extras.opaque?.let { entity.load(entity.reading(tagOf(it, id))) }
    entity.uuid = id
    if (entity !is HangingEntity) entity.snapTo(at, yaw, pitch)
    if (!keepCargo) entity.takeCargo()
    return entity.takeIf(level::addFreshEntity)
}

// What falls here is in the ledger already, or in a block of history
private fun Entity.becomes(state: BlockState) {
    load(reading(written().apply { store("BlockState", BlockState.CODEC, state) }))
    (this as? FallingBlockEntity)?.dropItem = false
}

private fun EntityShape.tagOf(kept: EntityExtras.Opaque, id: UUID): CompoundTag {
    val whole = EntityEssence.inflate(kept.bytes, id, x, y, z, yaw, pitch)
    val old = NbtIo.readCompressed(ByteArrayInputStream(whole), NbtAccounter.unlimitedHeap())
    val now = SharedConstants.getCurrentVersion().dataVersion().version()
    val tag = DataFixers.getDataFixer()
        .update(References.ENTITY, Dynamic(NbtOps.INSTANCE, old), NbtUtils.getDataVersion(old, now), now)
        .value as CompoundTag
    UNDER_WAY.forEach(tag::remove)
    if (tag.getFloatOr("Health", 1f) <= 0f) tag.remove("Health")
    return tag
}

private fun Entity.written(): CompoundTag =
    TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registryAccess()).also(::saveWithoutId).buildResult()

/**
 * Leash knots by the names history has for them: a fence gets another one every time.
 */
private object EntityAliases {
    private val byOldId = HashMap<UUID, UUID>()

    fun remember(recorded: UUID, actual: UUID) {
        if (recorded != actual) byOldId[recorded] = actual
    }

    fun resolve(level: ServerLevel, recorded: UUID): UUID {
        val actual = byOldId[recorded] ?: return recorded
        if (level.getEntity(actual) != null) return actual
        byOldId.remove(recorded)
        return recorded
    }
}
