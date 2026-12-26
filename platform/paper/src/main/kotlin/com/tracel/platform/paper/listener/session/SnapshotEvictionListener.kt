package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.capture.material.SnapshotEviction
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.EntitiesUnloadEvent

/**
 * Drops inventory snapshots of holders that left memory. Without it the differ keeps one per
 * chest and player ever seen; the next look at a returning holder starts from the ledger instead.
 */
class SnapshotEvictionListener(
    capture: EventCapture,
    private val eviction: SnapshotEviction,
) : TracelListener(capture) {
    @Observes(ignoreCancelled = false)
    fun onQuit(event: PlayerQuitEvent) {
        val uuid = event.player.uniqueId
        eviction.left(listOf(HolderId.Player(uuid), HolderId.PlayerStash(uuid)))
    }

    @Observes(ignoreCancelled = false)
    fun onChunkUnload(event: ChunkUnloadEvent) {
        val tiles = event.chunk.getTileEntities(false)
        if (tiles.isEmpty()) return
        val world = WorldId(event.world.uid)
        eviction.left(tiles.flatMap { tile ->
            listOfNotNull(
                HolderId.Block(world, tile.x, tile.y, tile.z),
                runCatching { tile.block.toHolderId() }.getOrNull()
            )
        })
    }

    @Observes(ignoreCancelled = false)
    fun onEntitiesUnload(event: EntitiesUnloadEvent) {
        if (event.entities.isEmpty()) return
        eviction.left(event.entities.map { HolderId.Entity(it.uniqueId) })
    }
}
