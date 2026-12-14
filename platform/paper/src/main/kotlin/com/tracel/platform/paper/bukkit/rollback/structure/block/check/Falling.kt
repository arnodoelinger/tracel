package com.tracel.platform.paper.bukkit.rollback.structure.block.check

import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.packPair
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
    if (blocks.isEmpty()) return emptyList()
    val spans = HashMap<Long, Span>(blocks.size)
    val chunks = LinkedHashSet<Long>(blocks.size)
    var seen = 0
    for ((at, target, expected) in blocks) {
        if (++seen % PAUSE_EVERY == 0) pause()
        if (!target.hasGravity() && !expected.hasGravity()) continue
        val column = packPair(at.x, at.z)
        val span = spans.getOrPut(column) { Span(at.y, at.y) }
        if (at.y < span.low) span.low = at.y
        if (at.y > span.high) span.high = at.y
        if (target.hasGravity() && !expected.hasGravity() && at.y > span.returned) span.returned = at.y
        chunks += chunkKey(at.x, at.z)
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

/**
 * What the steps do in one column.
 */
private class Span(var low: Int, var high: Int, var returned: Int = Int.MIN_VALUE)
