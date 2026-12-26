package com.tracel.platform.common.rollback.structure

import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.chunkKey
import com.tracel.engine.model.world.chunkKeyX
import com.tracel.engine.model.world.chunkKeyZ
import com.tracel.engine.model.world.packPair
import com.tracel.platform.common.rollback.block.falls
import com.tracel.platform.common.rollback.world.FALLING_BLOCK
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LiveWorld
import java.util.UUID

private const val PAUSE_EVERY = 64

private class Span(var low: Int, var high: Int, var returned: Int = Int.MIN_VALUE)

/**
 * The falling blocks that would land on what [blocks] write, or came from there.
 */
internal suspend fun overlappingFalling(
    world: LiveWorld,
    blocks: List<StructureStep.SetBlock>,
    pause: suspend () -> Unit,
): List<LiveEntity> {
    if (nothingFalls(world, blocks, pause)) return emptyList()
    val spans = HashMap<Long, Span>()
    val chunks = LinkedHashSet<Long>()
    var seen = 0
    blocks.eachBlock { _, x, y, z, target, expected ->
        if (++seen % PAUSE_EVERY == 0) pause()
        if (!target.falls && !expected.falls) return@eachBlock
        val span = spans.getOrPut(packPair(x, z)) { Span(y, y) }
        if (y < span.low) span.low = y
        if (y > span.high) span.high = y
        if (target.falls && !expected.falls && y > span.returned) span.returned = y
        chunks += chunkKey(x, z)
    }
    val out = ArrayList<LiveEntity>()
    for (key in chunks) {
        pause()
        for (entity in world.fallingIn(key)) {
            (val x, val y, val z) = entity.at
            val span = spans[packPair(x, z)] ?: continue
            if (y in span.low - 1..span.high + 1 || y < span.returned) out += entity
        }
    }
    return out
}

/**
 * The cells paintings and frames in and around [chunks] hang in, except the [gone] ones.
 */
internal suspend fun hangingCells(
    world: LiveWorld,
    chunks: Set<Long>,
    gone: Set<UUID>,
    pause: suspend () -> Unit,
): Set<BlockPos> {
    val out = HashSet<BlockPos>()
    val around = HashSet<Long>()
    for (key in chunks) for (dx in -1..1) for (dz in -1..1) around += packPair(chunkKeyX(key) + dx, chunkKeyZ(key) + dz)
    for (key in around) {
        pause()
        val cx = chunkKeyX(key)
        val cz = chunkKeyZ(key)
        if (!world.isLoaded(cx, cz) || !world.owns(cx, cz)) continue
        for (entity in world.entitiesIn(cx, cz)) {
            if (entity.id in gone || !entity.hangs) continue
            entity.box.eachCell { x, y, z -> out += BlockPos(world.id, x, y, z) }
        }
    }
    return out
}

private suspend fun nothingFalls(
    world: LiveWorld,
    blocks: List<StructureStep.SetBlock>,
    pause: suspend () -> Unit,
): Boolean {
    val chunks = HashSet<Long>()
    for (part in blocks.parts()) {
        pause()
        if (part is PackedBlocks) {
            if (part.shapes.any { it.falls }) chunks += chunkKey(part.x(0), part.z(0))
        } else for ((val at, val target, val expected) in part) {
            if (target.falls || expected.falls) chunks += chunkKey(at.x, at.z)
        }
    }
    return chunks.none { key ->
        pause()
        world.fallingIn(key).isNotEmpty()
    }
}

private fun LiveWorld.fallingIn(chunk: Long): List<LiveEntity> =
    entitiesIn(chunkKeyX(chunk), chunkKeyZ(chunk)).filter { it.type.value == FALLING_BLOCK }
