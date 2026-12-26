package com.tracel.platform.common.rollback.structure

import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.model.world.chunkKeyX
import com.tracel.engine.model.world.chunkKeyZ
import com.tracel.engine.model.world.packPair
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.paste.PalettePaste
import com.tracel.platform.common.rollback.world.LiveWorld

private const val SECTION = 16
private const val MAX_BLAZE_CHUNKS = 256

/**
 * Puts out the blaze around [chunks]: the fires in and beside them, then those beside these,
 * as far as it burns.
 *
 * One flame left next door burns down again what was just put back.
 * A fireplace burns on.
 */
internal suspend fun putOutBlaze(
    world: LiveWorld,
    chunks: Set<Long>,
    paste: PalettePaste?,
    owns: (Long) -> Boolean,
    pace: suspend () -> Unit,
    out: (StructureStep.SetBlock) -> Unit,
) {
    if (world.keepsFire) return
    val seen = HashSet<Long>()
    val next = ArrayDeque<Long>()
    fun around(key: Long) {
        for (dx in -1..1) for (dz in -1..1) {
            val beside = packPair(chunkKeyX(key) + dx, chunkKeyZ(key) + dz)
            if (seen.add(beside)) next += beside
        }
    }
    chunks.forEach(::around)
    val most = seen.size + MAX_BLAZE_CHUNKS
    while (next.isNotEmpty()) {
        val key = next.removeFirst()
        var burned = false
        for (y in world.minY until world.maxY step SECTION) {
            pace()
            if (!world.isLoaded(chunkKeyX(key), chunkKeyZ(key)) || !owns(key)) break
            if (putOutSection(world, chunkKeyX(key) shl TILE_SHIFT, y, chunkKeyZ(key) shl TILE_SHIFT, paste, out)) burned = true
        }
        if (burned && seen.size < most) around(key)
    }
}

private fun putOutSection(
    world: LiveWorld,
    x0: Int,
    y0: Int,
    z0: Int,
    paste: PalettePaste?,
    out: (StructureStep.SetBlock) -> Unit,
): Boolean {
    if (paste?.fireFreeAt(x0, y0, z0) == true) return false
    var burned = false
    for (y in y0 until y0 + SECTION) for (z in z0 until z0 + SECTION) for (x in x0 until x0 + SECTION) {
        if (BlockTrait.FIRE !in world.traitsAt(paste, x, y, z)) continue
        val block = world.blockAt(x, y, z)
        if (block.keepsFire) continue
        val flame = block.shape
        world.paint(x, y, z, AIR.data.value)
        out(StructureStep.SetBlock(BlockPos(world.id, x, y, z), AIR, flame))
        burned = true
    }
    return burned
}

private fun LiveWorld.traitsAt(paste: PalettePaste?, x: Int, y: Int, z: Int): Set<BlockTrait> =
    paste?.read(x, y, z)?.let(paste::kinds) ?: blockAt(x, y, z).traits
