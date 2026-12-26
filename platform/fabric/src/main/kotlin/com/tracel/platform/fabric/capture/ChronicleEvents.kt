package com.tracel.platform.fabric.capture

import com.tracel.engine.store.Chronicle
import com.tracel.platform.common.shadow.GenesisAudit
import com.tracel.platform.fabric.capture.entity.EntityCapture
import com.tracel.platform.fabric.server.worldId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents

/**
 * Tells what runs [now] which chunks, worlds and entities come and go.
 */
internal class ChronicleEvents(private val now: () -> Watching?) {
    class Watching(private val scope: CoroutineScope, private val chronicle: Chronicle, val genesis: GenesisAudit?, val entities: EntityCapture) {
        fun tell(work: suspend Chronicle.() -> Unit) {
            val _ = scope.launch { chronicle.work() }
        }
    }

    fun register() {
        ServerChunkEvents.CHUNK_LOAD.register { level, chunk, fresh ->
            now()?.genesis?.loaded(level.worldId, chunk.pos.x(), chunk.pos.z(), fresh)
            if (!fresh) now()?.tell { warm(level.worldId, chunk.pos.x(), chunk.pos.z()) }
        }
        ServerChunkEvents.CHUNK_UNLOAD.register { level, chunk ->
            now()?.tell { quiet(level.worldId, chunk.pos.x(), chunk.pos.z()) }
        }
        ServerLevelEvents.UNLOAD.register { _, level -> now()?.tell { retire(level.worldId) } }
        ServerEntityEvents.ENTITY_LOAD.register { entity, _ -> now()?.entities?.appeared(entity) }
        ServerEntityEvents.ENTITY_UNLOAD.register { entity, _ -> now()?.entities?.left(entity) }
    }
}
