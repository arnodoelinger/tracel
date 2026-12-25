package com.tracel.platform.fabric.capture.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.fabric.server.cell
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.state.properties.ChestType

/**
 * Tells what runs [now] who left with their things, and who came back.
 */
internal class ItemEvents(private val now: () -> ItemCapture?) {
    fun register() {
        ServerPlayConnectionEvents.DISCONNECT.register { gone, _ ->
            val player = gone.player.uuid
            now()?.eviction?.left(listOf(HolderId.Player(player), HolderId.PlayerStash(player)))
        }
        ServerChunkEvents.CHUNK_UNLOAD.register { level, chunk ->
            now()?.eviction?.left(chunk.blockEntities.values.flatMap { tile ->
                val state = tile.blockState
                val double = state.block is ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                val other = if (double) tile.blockPos.relative(ChestBlock.getConnectedDirection(state)) else null
                listOfNotNull(tile.blockPos, other).map { HolderId.Block(level.cell(it)) }
            })
        }
        ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ ->
            if (entity.canCarry) now()?.eviction?.left(listOf(HolderId.Entity(entity.uuid)))
        }
        ServerPlayerEvents.AFTER_RESPAWN.register { _, player, _ -> now()?.material?.reads?.respawned(player.uuid) }
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register { player, from, _ ->
            val items = now() ?: return@register
            if (!items.logs(from)) items.material.reads.scheduleRebaseline(items.pockets(player))
        }
    }
}
