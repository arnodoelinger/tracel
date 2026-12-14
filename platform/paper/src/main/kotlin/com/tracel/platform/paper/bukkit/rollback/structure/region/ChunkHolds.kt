package com.tracel.platform.paper.bukkit.rollback.structure.region

import com.tracel.engine.rollback.structure.ChunkHold
import com.tracel.model.world.BlockPos
import com.tracel.platform.common.failure.awaitOrNull
import com.tracel.platform.paper.bukkit.world.releaseTicket
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.rollback.StructureRestorer

/**
 * Has the chunk of [anchor] loaded, off the thread that will write, and keeps it so until the hold is let go.
 */
internal suspend fun StructureRestorer.holdChunk(anchor: BlockPos): ChunkHold? {
    val world = worldOf(anchor.world) ?: return null
    val cx = anchor.x shr 4
    val cz = anchor.z shr 4
    if (!runCatching { world.isChunkLoaded(cx, cz) }.getOrDefault(false)) {
        world.getChunkAtAsync(cx, cz).awaitOrNull()
    }
    if (!runCatching { world.addPluginChunkTicket(cx, cz, services.plugin) }.getOrDefault(false)) return null
    return ChunkHold { world.releaseTicket(cx, cz, services.plugin) }
}
