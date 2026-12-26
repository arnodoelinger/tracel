package com.tracel.platform.fabric.server

import com.mojang.math.Transformation
import com.tracel.platform.common.scrub.Outline
import com.tracel.platform.fabric.live.BlockStates
import com.tracel.platform.fabric.live.reading
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.Brightness
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.ValueInput
import org.joml.Quaternionf
import org.joml.Vector3f

private const val FULL_LIGHT = 15

/**
 * One line of an outline, which no world has: only packets of it go out.
 */
internal class DisplayBeam(level: ServerLevel, private val line: Outline.Line, thick: Float) {
    private val display = checkNotNull(
        BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("block_display")).create(level, EntitySpawnReason.LOAD),
    ).also { it.load(it.look(thick, 0)) }

    val id: Int get() = display.id
    val appears: Packet<ClientGamePacketListener> get() = ClientboundAddEntityPacket(display, 0, BlockPos(line.x, line.y, line.z))
    val looks: Packet<ClientGamePacketListener> get() = ClientboundSetEntityDataPacket(id, display.entityData.nonDefaultValues.orEmpty())

    fun fade(ticks: Int) = display.load(display.look(0f, ticks))

    private fun Entity.look(thick: Float, ticks: Int): ValueInput {
        val size = Vector3f(line.dx + thick, line.dy + thick, line.dz + thick)
        val tag = CompoundTag().apply {
            store(Display.BlockDisplay.TAG_BLOCK_STATE, BlockState.CODEC, checkNotNull(BlockStates.of("minecraft:white_concrete")))
            store(Display.TAG_BRIGHTNESS, Brightness.CODEC, Brightness(FULL_LIGHT, FULL_LIGHT))
            store(
                Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC,
                Transformation(Vector3f(-thick / 2), Quaternionf(), size, Quaternionf()),
            )
            putFloat(Display.TAG_WIDTH, line.length + 2f)
            putFloat(Display.TAG_HEIGHT, line.length + 2f)
            putInt(Display.TAG_TRANSFORMATION_INTERPOLATION_DURATION, ticks)
            // The client starts over when it is told, and it is only told what is not zero
            putInt(Display.TAG_TRANSFORMATION_START_INTERPOLATION, -1)
        }
        return reading(tag)
    }
}
