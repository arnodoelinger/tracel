package com.tracel.platform.game.entity

import com.mojang.serialization.Dynamic
import com.tracel.engine.model.world.entity.EntityExtras
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.opaque
import com.tracel.engine.model.world.entity.vehicle
import com.tracel.platform.common.capture.nbt.EntityEssence
import com.tracel.platform.common.util.geometry.Facing
import com.tracel.platform.common.util.geometry.facingFromPose
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.tagInput
import com.tracel.platform.game.tagOutput
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.UUIDUtil
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.NbtUtils
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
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
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.io.ByteArrayInputStream
import java.util.UUID

private const val DRIFTED = 1.0

// What it carries is the ledger's, and stays as it is
private val CARGO = listOf(
    "Items", "Inventory", "Item", "ItemDropChance", "equipment", "drop_chances", "ChestedHorse",
)

// It would turn into another entity on the next tick, or be dead again
private val UNDER_WAY = listOf("DrownedConversionTime", "ConversionTime", "DeathTime", "HurtTime")

/**
 * Puts this back into [level]: the live entity takes this look if it is still there,
 * else it is spawned. A new one is handed to [strip] first: what it carries is the ledger's.
 */
public fun EntityShape.spawnInto(level: ServerLevel, id: UUID, resurrect: Boolean, strip: (Entity) -> Unit): Entity? {
    val at = Vec3(x, y, z)
    val knot = level.getEntitiesOfClass(LeashFenceKnotEntity::class.java, AABB(BlockPos.containing(at)))
        .firstOrNull { it.type.kind == type }
    // The game keeps one per fence
    if (knot != null) EntityAliases.remember(id, knot.uuid)
    val self = knot ?: level.getEntity(id)?.takeIf { !it.isRemoved }
    return self?.also { settle(it, at) } ?: if (resurrect) spawned(level, id, at, strip) else null
}

public fun Entity.reading(tag: CompoundTag): ValueInput = tagInput(registryAccess(), tag)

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

private fun EntityShape.spawned(level: ServerLevel, id: UUID, at: Vec3, strip: (Entity) -> Unit): Entity? {
    val kind = Identifier.tryParse(type.value)?.let { BuiltInRegistries.ENTITY_TYPE.getOptional(it).orElse(null) } ?: return null
    val entity = kind.create(level, EntitySpawnReason.LOAD) ?: return null
    val falling = extras as? EntityExtras.Falling
    if (falling != null) entity.becomes(BlockStates.of(falling.data.value) ?: return null)
    val kept = extras.opaque
    if (kept != null) entity.load(entity.reading(tagOf(kept, id))) else if (entity is HangingEntity) entity.hangs(at, facingFromPose(yaw, pitch))
    entity.uuid = id
    if (entity !is HangingEntity) entity.snapTo(at, yaw, pitch)
    strip(entity)
    return entity.takeIf(level::addFreshEntity)
}

// What falls here is in the ledger already, or in a block of history
private fun Entity.becomes(state: BlockState) {
    load(reading(written().apply { store("BlockState", BlockState.CODEC, state) }))
    (this as? FallingBlockEntity)?.dropItem = false
}

// A frame and a painting each have a name of their own for the side
private fun HangingEntity.hangs(at: Vec3, side: Facing) {
    val facing = Direction.valueOf(side.name)
    load(reading(written().apply {
        store("Pos", Vec3.CODEC, at)
        store("block_pos", BlockPos.CODEC, BlockPos.containing(at))
        putByte("Facing", facing.get3DDataValue().toByte())
        putByte("facing", facing.get2DDataValue().toByte())
    }))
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

private fun Entity.written(): CompoundTag = tagOutput(registryAccess()).also(::saveWithoutId).buildResult()
