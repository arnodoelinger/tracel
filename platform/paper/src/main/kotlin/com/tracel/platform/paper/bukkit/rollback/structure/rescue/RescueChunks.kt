package com.tracel.platform.paper.bukkit.rollback.structure.rescue

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.chunkKey
import com.tracel.platform.paper.bukkit.world.ownsChunkAt
import com.tracel.platform.paper.features.rollback.StructureRestorer
import kotlinx.coroutines.withContext
import org.bukkit.World
import org.bukkit.util.BoundingBox
import kotlin.math.floor

/**
 * Rescue chunks.
 */
internal suspend fun <T> StructureRestorer.inChunk(world: World, x: Int, y: Int, z: Int, work: () -> T): T =
    if (ownsChunkAt(world, x, z)) work()
    else withContext(schedulers.region(HolderId.Block(WorldId(world.uid), x, y, z))) { work() }

/**
 * Cells by chunk.
 */
internal fun cellsByChunk(box: BoundingBox): Collection<List<IntArray>> {
    val groups = HashMap<Long, MutableList<IntArray>>()
    for (x in floor(box.minX).toInt()..floor(box.maxX - 1e-4).toInt())
        for (y in floor(box.minY).toInt()..floor(box.maxY - 1e-4).toInt())
            for (z in floor(box.minZ).toInt()..floor(box.maxZ - 1e-4).toInt())
                groups.getOrPut(chunkKey(x, z)) { ArrayList() } += intArrayOf(x, y, z)
    return groups.values
}
