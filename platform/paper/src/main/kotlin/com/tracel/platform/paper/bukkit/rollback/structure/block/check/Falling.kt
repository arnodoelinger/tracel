package com.tracel.platform.paper.bukkit.rollback.structure.block.check

import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.packPair
import com.tracel.platform.common.geometry.chunkKey
import com.tracel.platform.common.geometry.chunkKeyX
import com.tracel.platform.common.geometry.chunkKeyZ
import org.bukkit.World
import org.bukkit.entity.FallingBlock

private const val PAUSE_EVERY = 64 // TODO: leave 64?

/**
 * Falling blocks the steps would collide with, and the ones still in flight below a block
 * the steps put back: the log keeps no flight, so the column is how they are found.
 */
internal suspend fun overlappingFalling(
    world: World,
    blocks: List<StructureStep.SetBlock>,
    pause: suspend () -> Unit = {},
): List<FallingBlock> {
    if (nothingFalls(world, blocks, pause)) return emptyList()
    val spans = HashMap<Long, Span>()
    val chunks = LinkedHashSet<Long>()
    var seen = 0
    blocks.eachBlock { _, x, y, z, target, expected ->
        if (++seen % PAUSE_EVERY == 0) pause()
        if (!target.hasGravity() && !expected.hasGravity()) return@eachBlock
        val span = spans.getOrPut(packPair(x, z)) { Span(y, y) }
        if (y < span.low) span.low = y
        if (y > span.high) span.high = y
        if (target.hasGravity() && !expected.hasGravity() && y > span.returned) span.returned = y
        chunks += chunkKey(x, z)
    }
    val out = ArrayList<FallingBlock>()
    for (key in chunks) {
        pause()
        for (entity in world.getChunkAt(chunkKeyX(key), chunkKeyZ(key)).entities) {
            if (entity !is FallingBlock) continue
            val loc = entity.location
            val column = packPair(loc.blockX, loc.blockZ)
            val span = spans[column] ?: continue
            val overlaps = loc.blockY >= span.low - 1 && loc.blockY <= span.high + 1
            if (overlaps || loc.blockY < span.returned) out += entity
        }
    }
    return out
}

private suspend fun nothingFalls(
    world: World,
    blocks: List<StructureStep.SetBlock>,
    pause: suspend () -> Unit,
): Boolean {
    val chunks = HashSet<Long>()
    for (part in blocks.parts()) {
        pause()
        if (part is PackedBlocks) {
            if (part.shapes.any { it.hasGravity() }) chunks += chunkKey(part.x(0), part.z(0))
        } else for (step in part) {
            if (step.target.hasGravity() || step.expected.hasGravity()) chunks += chunkKey(step.at.x, step.at.z)
        }
    }
    return chunks.none { key ->
        pause()
        world.getChunkAt(chunkKeyX(key), chunkKeyZ(key)).entities.any { it is FallingBlock }
    }
}

/**
 * What the steps do in one column.
 */
private class Span(var low: Int, var high: Int, var returned: Int = Int.MIN_VALUE)
