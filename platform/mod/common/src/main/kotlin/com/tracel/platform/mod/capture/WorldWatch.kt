package com.tracel.platform.mod.capture

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.store.Chronicle
import com.tracel.platform.common.shadow.GenesisAudit
import com.tracel.platform.mod.capture.entity.EntityCapture
import com.tracel.platform.mod.capture.items.ItemCapture
import com.tracel.platform.mod.capture.items.canCarry
import com.tracel.platform.mod.server.cell
import com.tracel.platform.mod.server.worldId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.level.chunk.LevelChunk

/**
 * Which chunks, worlds and entities come and go.
 *
 * Without [live] nobody hears of them.
 */
internal object WorldWatch {
    @Volatile
    var live: Watching? = null

    class Watching(
        private val scope: CoroutineScope,
        private val chronicle: Chronicle,
        val genesis: GenesisAudit?,
        val entities: EntityCapture,
        val items: ItemCapture,
    ) {
        fun tell(work: suspend Chronicle.() -> Unit) {
            val _ = scope.launch { chronicle.work() }
        }
    }

    /**
     * [chunk] was loaded, and is [fresh] if it was made just now.
     */
    fun loaded(level: ServerLevel, chunk: LevelChunk, fresh: Boolean) {
        val now = live ?: return
        now.genesis?.loaded(level.worldId, chunk.pos.x(), chunk.pos.z(), fresh)
        if (!fresh) now.tell { warm(level.worldId, chunk.pos.x(), chunk.pos.z()) }
    }

    fun unloaded(level: ServerLevel, chunk: LevelChunk) {
        val now = live ?: return
        now.tell { quiet(level.worldId, chunk.pos.x(), chunk.pos.z()) }
        now.items.eviction.left(chunk.blockEntities.values.flatMap { tile ->
            val state = tile.blockState
            val double = state.block is ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE
            val other = if (double) tile.blockPos.relative(ChestBlock.getConnectedDirection(state)) else null
            listOfNotNull(tile.blockPos, other).map { HolderId.Block(level.cell(it)) }
        })
    }

    fun unloaded(level: ServerLevel) {
        live?.tell { retire(level.worldId) }
    }

    @JvmStatic
    fun appeared(entity: Entity) {
        live?.entities?.appeared(entity)
    }

    @JvmStatic
    fun left(entity: Entity) {
        val now = live ?: return
        now.entities.left(entity)
        if (entity.canCarry) now.items.eviction.left(listOf(HolderId.Entity(entity.uuid)))
    }
}
