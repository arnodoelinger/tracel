package com.tracel.platform.fabric.capture.entity

import com.tracel.engine.model.world.OpaqueBytes
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.entity.EntityExtras
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.leashed
import com.tracel.engine.model.world.entity.riding
import com.tracel.platform.common.capture.nbt.EntityEssence
import com.tracel.platform.fabric.server.LOG
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.NbtUtils
import net.minecraft.resources.Identifier
import net.minecraft.util.ProblemReporter
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Leashable
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.storage.TagValueOutput
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level

// What it carries is counted by the ledger, and who rides it is written on them
private val CARGO = listOf("Items", "Inventory", "Item", "ItemDropChance", "Passengers")
private const val EQUIPMENT = "equipment"

// A drop chance from here on means somebody gave it that
private const val GIVEN = 1.0f

private val huge = ConcurrentHashMap.newKeySet<String>()

/**
 * How this looks to history, without what it carries.
 */
internal fun Entity.toShape(): EntityShape = EntityShape(
    type = type.kind,
    x = x,
    y = y,
    z = z,
    yaw = yRot,
    pitch = xRot,
    extras = extras(),
)

private fun Entity.extras(): EntityExtras? {
    if (this is FallingBlockEntity) return EntityExtras.Falling(BlockDataKey(BlockStateParser.serialize(blockState)))
    val holder = (this as? Leashable)?.leashHolder?.takeIf { it !is Player }?.uuid
    val seat = vehicle?.uuid
    val room = OpaqueBytes.MAX_BYTES - listOfNotNull(holder, seat).size * OpaqueBytes.LINK_BYTES
    return riding(leashed(pose(room), holder), seat)
}

private fun Entity.pose(room: Int): EntityExtras? = runCatching {
    val written = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registryAccess())
    written.putString("id", type.kind.value)
    saveWithoutId(written)
    CARGO.forEach(written::discard)
    val tag = written.buildResult()
    undress(tag)
    val out = ByteArrayOutputStream()
    NbtIo.writeCompressed(NbtUtils.addCurrentDataVersion(tag), out)
    val full = out.toByteArray()
    val slim = EntityEssence.slim(full) { attributeDefault(it) } ?: full
    if (slim.size <= room) return EntityExtras.Opaque(slim)
    if (huge.add(type.id)) LOG.warning(
        "${type.id} takes ${slim.size} bytes, more than the $room a record of the world log can hold. " +
                "It will be restored without its detail."
    )
    null
}.getOrElse {
    LOG.log(Level.FINE, "Could not capture entity ${type.id} in full", it)
    null
}

private fun Entity.undress(tag: CompoundTag) {
    val worn = tag.getCompoundOrEmpty(EQUIPMENT)
    if (worn.isEmpty) return
    for (slot in EquipmentSlot.entries) if (isCargo(slot)) worn.remove(slot.serializedName)
    if (worn.isEmpty) tag.remove(EQUIPMENT)
}

private fun Entity.isCargo(slot: EquipmentSlot): Boolean =
    this is ArmorStand || this is Mob && dropChances.byEquipment(slot) >= GIVEN

private fun Entity.attributeDefault(id: String): Double? {
    val key = Identifier.tryParse(id) ?: return null
    val attribute = BuiltInRegistries.ATTRIBUTE.get(key).orElse(null) ?: return null
    return (this as? LivingEntity)?.getAttribute(attribute)?.attribute?.value()?.defaultValue
}
