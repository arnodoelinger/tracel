package com.tracel.platform.common.rollback.structure.rescue

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.structure.StructureRestorer
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.rollback.world.isLiquid

private const val SEARCH_RADIUS = 8
private const val SEARCH_DOWN = 4
private const val SURFACE_RADIUS = 24

private class Spot(val at: BlockPos, val score: Int)

/**
 * Places near [from] where somebody can stand.
 */
internal class SafeSpots(private val restorer: StructureRestorer, private val world: LiveWorld, private val from: BlockPos) {
    /**
     * The nearest one, up to [up] blocks higher; if there is none, the nearest under the sky.
     */
    suspend fun find(up: Int): BlockPos? =
        nearest(SEARCH_RADIUS) { _, _ -> from.y..from.y + up }
            ?: nearest(SEARCH_RADIUS) { _, _ -> from.y - SEARCH_DOWN until from.y }
            ?: nearest(SURFACE_RADIUS) { x, z -> (world.surfaceAt(x, z) + 1).let { it..it } }

    private suspend fun nearest(radius: Int, heights: (Int, Int) -> IntRange): BlockPos? {
        var best: Spot? = null
        for (cx in (from.x - radius shr TILE_SHIFT)..(from.x + radius shr TILE_SHIFT))
            for (cz in (from.z - radius shr TILE_SHIFT)..(from.z + radius shr TILE_SHIFT)) {
                val known = best
                best = restorer.inChunk(world, cx, cz) {
                    if (world.isLoaded(cx, cz)) nearestIn(cx, cz, radius, heights, known) else known
                }
            }
        return best?.at
    }

    private fun nearestIn(cx: Int, cz: Int, radius: Int, heights: (Int, Int) -> IntRange, known: Spot?): Spot? {
        var best = known
        for (x in maxOf(cx shl TILE_SHIFT, from.x - radius)..minOf((cx shl TILE_SHIFT) + 15, from.x + radius))
            for (z in maxOf(cz shl TILE_SHIFT, from.z - radius)..minOf((cz shl TILE_SHIFT) + 15, from.z + radius)) {
                val aside = (x - from.x) * (x - from.x) + (z - from.z) * (z - from.z)
                val near = radius == SEARCH_RADIUS
                for (y in heights(x, z)) {
                    if (y <= world.minY || y + 1 >= world.maxY) continue
                    val up = y - from.y
                    val score = aside + if (near) up * up * (if (up < 0) 6 else 2) else 0
                    if (best != null && score >= best.score || !standable(x, y, z)) continue
                    best = Spot(BlockPos(world.id, x, y, z), score)
                }
            }
        return best
    }

    private fun standable(x: Int, y: Int, z: Int): Boolean {
        if (!world.blockAt(x, y, z).isFree || !world.blockAt(x, y + 1, z).isFree) return false
        val floor = world.blockAt(x, y - 1, z)
        return !floor.hurts && !floor.isLiquid && !floor.letsThrough && floor.boxes.any { it.maxY >= 1.0 - 1e-4 }
    }

    private val LiveBlock.isFree: Boolean get() = letsThrough && !isLiquid && !hurts
}
