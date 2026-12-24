package com.tracel.platform.paper.bukkit.rollback.structure.block

import com.tracel.engine.common.io.awaitOrNull
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.geometry.chunkKeyX
import com.tracel.platform.common.geometry.chunkKeyZ
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.platform.paper.services.monitoring.ENTITY_WEIGHT
import com.tracel.platform.paper.services.monitoring.Throttle
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData

private val airBlock by lazy { Material.AIR.createBlockData() }

/**
 * Block position.
 */
internal fun World.blockAt(at: BlockPos): Block = getBlockAt(at.x, at.y, at.z)

/**
 * Cached air state. Created on first use, on the server.
 */
internal fun airBlockData(): BlockData = airBlock

/**
 * Write [data] with physics off.
 *
 * A bound [PalettePaste] puts plain states straight into the section. Tiles and a paste that
 * cannot see the chunk still go through `Bukkit`.
 */
internal fun Block.paint(data: BlockData) {
    val paste = PalettePaste.current()
    if (paste != null && paste.replace(x, y, z, data)) return
    setBlockData(data, false)
}

/**
 * Load chunks.
 */
internal suspend fun StructureRestorer.loadChunks(
    world: World,
    chunks: Set<Long>,
    throttle: Throttle,
    checkpoint: suspend () -> Unit,
) {
    for (key in chunks) {
        val x = chunkKeyX(key)
        val z = chunkKeyZ(key)
        if (runCatching { world.isChunkLoaded(x, z) }.getOrDefault(false)) continue
        throttle.leave()
        try {
            world.getChunkAtAsync(x, z).awaitOrNull()
        } finally {
            throttle.enter()
        }
        if (throttle.spent(ENTITY_WEIGHT)) checkpoint()
    }
}
