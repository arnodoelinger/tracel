package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.PendingCaptures
import com.tracel.platform.paper.listener.TracelListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.EntitiesUnloadEvent
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Drops inventory snapshots of holders that left memory. Without it the differ keeps one per
 * chest and player ever seen; the next look at a returning holder starts from the ledger instead.
 */
class SnapshotEvictionListener(
    capture: EventCapture,
    private val scope: CoroutineScope,
    private val differ: SnapshotDiffer,
    private val pending: PendingCaptures,
) : TracelListener(capture) {
    private val queued = ConcurrentLinkedQueue<HolderId>()
    private val draining = AtomicBoolean()

    @Observes(ignoreCancelled = false)
    fun onQuit(event: PlayerQuitEvent) {
        val uuid = event.player.uniqueId
        forgetLater(listOf(HolderId.Player(uuid), HolderId.PlayerStash(uuid)))
    }

    @Observes(ignoreCancelled = false)
    fun onChunkUnload(event: ChunkUnloadEvent) {
        val tiles = event.chunk.getTileEntities(false)
        if (tiles.isEmpty()) return
        val world = WorldId(event.world.uid)
        forgetLater(tiles.flatMap { tile ->
            listOfNotNull(
                HolderId.Block(world, tile.x, tile.y, tile.z),
                runCatching { tile.block.toHolderId() }.getOrNull()
            )
        })
    }

    @Observes(ignoreCancelled = false)
    fun onEntitiesUnload(event: EntitiesUnloadEvent) {
        if (event.entities.isEmpty()) return
        forgetLater(event.entities.map { HolderId.Entity(it.uniqueId) })
    }

    private fun forgetLater(holders: List<HolderId>) {
        queued += holders
        if (!draining.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (queued.isNotEmpty()) {
                    val batch = ArrayList<HolderId>()
                    while (true) batch += queued.poll() ?: break
                    pending.await()
                    for (holder in batch) differ.forget(holder)
                }
            } finally {
                draining.set(false)
                if (queued.isNotEmpty()) forgetLater(emptyList())
            }
        }
    }
}
