package com.tracel.platform.common.rollback.structure.rescue

import com.tracel.engine.model.rollback.eachCell
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.chunkKey
import com.tracel.engine.model.world.chunkKeyX
import com.tracel.engine.model.world.chunkKeyZ
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.structure.StructureRestorer
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.rollback.world.isLiquid
import kotlin.math.floor

private const val FALL_TOLERANCE = 3

/**
 * What can hurt somebody where they are.
 */
internal class Danger(private val restorer: StructureRestorer, private val world: LiveWorld) {
    suspend fun threatens(box: Box, flying: Boolean, underfoot: Boolean): Boolean {
        val cells = HashMap<Long, MutableList<BlockPos>>()
        box.eachCell { x, y, z -> cells.getOrPut(chunkKey(x, z)) { ArrayList() } += BlockPos(world.id, x, y, z) }
        for ([chunk, inside] in cells) {
            val bad = restorer.inChunk(world, chunkKeyX(chunk), chunkKeyZ(chunk)) {
                inside.any { at ->
                    val block = world.blockAt(at)
                    block.hurts || block.stops(at, box)
                }
            }
            if (bad) return true
        }
        return !flying && underfoot && !hasGround(box)
    }

    private suspend fun hasGround(box: Box): Boolean {
        val feet = floor(box.minY - 1e-4).toInt()
        val columns = HashMap<Long, MutableList<BlockPos>>()
        for (x in floor(box.minX).toInt()..floor(box.maxX).toInt()) for (z in floor(box.minZ).toInt()..floor(box.maxZ).toInt())
            columns.getOrPut(chunkKey(x, z)) { ArrayList() } += BlockPos(world.id, x, feet, z)
        for ([chunk, under] in columns) {
            val cx = chunkKeyX(chunk)
            val cz = chunkKeyZ(chunk)
            val grounded = restorer.inChunk(world, cx, cz) {
                // A chunk nobody loaded is no evidence of a hole
                !world.isLoaded(cx, cz) || (0..FALL_TOLERANCE).any { down ->
                    under.any { (val x, val z) -> world.blockAt(x, feet - down, z).let { !it.hurts && (it.isLiquid || !it.letsThrough) } }
                }
            }
            if (grounded) return true
        }
        return false
    }

    private fun LiveBlock.stops(at: BlockPos, box: Box): Boolean =
        !letsThrough && boxes.any { it.shifted(at.x.toDouble(), at.y.toDouble(), at.z.toDouble()).overlaps(box) }
}
