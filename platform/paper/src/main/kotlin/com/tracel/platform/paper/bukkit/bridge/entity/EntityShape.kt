package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.engine.common.io.failed
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.OpaqueBytes
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.entity.EntityExtras
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.leashed
import com.tracel.engine.model.world.entity.riding
import com.tracel.platform.common.capture.nbt.EntityEssence
import com.tracel.platform.common.util.runtime.Warnings
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.ledger.entity.restoreCargoSurfaces
import com.tracel.platform.paper.bukkit.ledger.entity.shapeCargoSurfaces
import com.tracel.platform.paper.listener.world.kind
import io.papermc.paper.entity.EntitySerializationFlag
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Registry
import org.bukkit.attribute.Attributable
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import java.util.logging.Level
import java.util.logging.Logger

private val logger = Logger.getLogger("EntityShapes")

/**
 * Block this entity occupies. Used as the world-log coordinate, not the exact pose.
 */
fun Entity.toBlockPos(): BlockPos = location.toBlockPos()

/**
 * The block this location is in.
 */
fun Location.toBlockPos(): BlockPos = BlockPos(WorldId(world.uid), blockX, blockY, blockZ)

/**
 * Pose for the world log: type, location, facing, `NBT` without cargo.
 *
 * Cargo is the ledger's. Serializing with items still in the hull would duplicate them
 * into the world log and deliver a second copy on restore.
 */
fun Entity.toShape(): EntityShape = EntityShape(
    type.kind(),
    location.x,
    location.y,
    location.z,
    location.yaw,
    location.pitch,
    entityExtras(this),
)

/**
 * Falling-block extras if this is sand in the air; otherwise opaque `NBT` plus
 * leash / vehicle UUIDs.
 */
private fun entityExtras(entity: Entity): EntityExtras? {
    FallingBlockAdapter.extrasOf(entity)?.let { return it }
    val leash = entity.leashedTo()
    val recorded = leash?.takeIf { it !is Player }?.uniqueId
    val seat = entity.ridingOn()?.uniqueId
    return riding(leashed(snapshotOf(entity, recorded != null, seat != null), recorded), seat)
}

/**
 * `NBT` of the empty hull. Cargo is stripped first and put back in `finally`.
 *
 * If emptying fails, nothing is recorded: a pose with items in `NBT` is a dupe waiting to happen.
 * If the blob is larger than the world-log extras budget (minus leash / vehicle bytes), the
 * hull restores without detail rather than truncating.
 */
@Suppress("DEPRECATION")
private fun snapshotOf(entity: Entity, leashed: Boolean, riding: Boolean): EntityExtras? = runCatching {
    val surfaces = entity.shapeCargoSurfaces()
    val cargo = surfaces.associateWith { it.save(entity) }
    try {
        for (surface in surfaces) surface.empty(entity)
        val left =
            buildList { for (surface in surfaces) surface.collect(entity) { if (it != null && !it.isEmpty) add(it) } }
        if (left.isNotEmpty()) {
            Warnings.once(logger, "cargo:${entity.type}") {
                "${entity.type} could not be emptied before being captured. Its pose is not recorded, " +
                        "because that would carry its contents into the world log."
            }
            return@runCatching null
        }
        val full = Bukkit.getUnsafe().serializeEntity(entity, EntitySerializationFlag.FORCE)
        val nbt = EntityEssence.slim(full) { attributeDefault(entity, it) } ?: full
        val links = (if (leashed) OpaqueBytes.LINK_BYTES else 0) + if (riding) OpaqueBytes.LINK_BYTES else 0
        val room = OpaqueBytes.MAX_BYTES - links
        if (nbt.size > room) {
            Warnings.once(logger, "huge:${entity.type}") {
                "${entity.type} serializes to ${nbt.size} bytes, past the $room a " +
                        "world-log record can hold. It will be restored without its detail."
            }
            return@runCatching null
        }
        EntityExtras.Opaque(nbt)
    } finally {
        entity.restoreCargoSurfaces(cargo)
    }
}.getOrElse {
    logger.failed("Could not capture entity ${entity.type} in full", it, level = Level.FINE)
    null
}

/**
 * What the attribute [id] is for this species, or `null` for an entity without it.
 */
@Suppress("DEPRECATION")
private fun attributeDefault(entity: Entity, id: String): Double? {
    val attribute = NamespacedKey.fromString(id)?.let { Registry.ATTRIBUTE.get(it) } ?: return null
    return (entity as? Attributable)?.getAttribute(attribute)?.defaultValue
}
