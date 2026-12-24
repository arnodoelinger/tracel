package com.tracel.platform.paper.listener.world.chronicle

import com.tracel.annotations.Observes
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.store.Chronicle
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldUnloadEvent

/**
 * The server's own working set, handed to the chronicle: a chunk that unloads will not change until
 * it loads again, so its capsule can be filed now; a chunk that loads is where someone is about to look,
 * so its history is pulled close.
 *
 * Neither waits on the event thread.
 */
internal class ChronicleListener(
    capture: EventCapture,
    private val scope: CoroutineScope,
    private val chronicle: Chronicle,
) : TracelListener(capture) {
    @Observes
    fun onUnload(event: ChunkUnloadEvent) {
        val world = WorldId(event.world.uid)
        val chunk = event.chunk
        val x = chunk.x
        val z = chunk.z
        scope.launch { chronicle.quiet(world, x, z) }
    }

    @Observes
    fun onWorldUnload(event: WorldUnloadEvent) {
        val world = WorldId(event.world.uid)
        scope.launch { chronicle.retire(world) }
    }

    @Observes
    fun onLoad(event: ChunkLoadEvent) {
        if (event.isNewChunk) return
        val world = WorldId(event.world.uid)
        val chunk = event.chunk
        val x = chunk.x
        val z = chunk.z
        scope.launch { chronicle.warm(world, x, z) }
    }
}
