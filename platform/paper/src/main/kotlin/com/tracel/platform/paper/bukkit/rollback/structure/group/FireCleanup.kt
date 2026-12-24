package com.tracel.platform.paper.bukkit.rollback.structure.group

import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.geometry.chunkKey
import com.tracel.platform.common.geometry.chunkKeyX
import com.tracel.platform.common.geometry.chunkKeyZ
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.rollback.structure.block.PalettePaste
import com.tracel.platform.paper.bukkit.rollback.structure.block.airBlockData
import com.tracel.platform.paper.bukkit.rollback.structure.block.paint
import com.tracel.platform.paper.cartridges.common.AIR
import com.tracel.platform.paper.cartridges.hazard.isFireBlock
import com.tracel.platform.paper.cartridges.hazard.keepsFire
import org.bukkit.World

private const val SECTION = 16
private const val MAX_BLAZE_CHUNKS = 256

/**
 * Puts out the blaze around [chunks]: the fires in and beside them, then those beside these, as far as it burns.
 *
 * One flame left next door burns down again what was just put back. A fireplace burns on.
 */
internal suspend fun putOutBlaze(
    world: World,
    chunks: Set<Long>,
    paste: PalettePaste?,
    owns: (Long) -> Boolean,
    pace: suspend () -> Unit,
    out: (StructureStep.SetBlock) -> Unit,
) {
    if (world.keepsFire()) return
    val seen = HashSet<Long>()
    val next = ArrayDeque<Long>()
    fun around(key: Long) {
        for (dx in -1..1) for (dz in -1..1) {
            val beside = chunkKey((chunkKeyX(key) + dx) shl 4, (chunkKeyZ(key) + dz) shl 4)
            if (seen.add(beside)) next += beside
        }
    }
    chunks.forEach(::around)
    val most = seen.size + MAX_BLAZE_CHUNKS
    while (next.isNotEmpty()) {
        val key = next.removeFirst()
        var burned = false
        for (y in world.minHeight until world.maxHeight step SECTION) {
            pace()
            if (!world.isChunkLoaded(chunkKeyX(key), chunkKeyZ(key)) || !owns(key)) break
            if (putOutSection(world, chunkKeyX(key) shl 4, y, chunkKeyZ(key) shl 4, paste, out)) burned = true
        }
        if (burned && seen.size < most) around(key)
    }
}

private fun putOutSection(
    world: World,
    x0: Int,
    y0: Int,
    z0: Int,
    paste: PalettePaste?,
    out: (StructureStep.SetBlock) -> Unit,
): Boolean {
    if (paste?.fireFreeAt(x0, y0, z0) == true) return false
    var burned = false
    for (y in y0 until y0 + SECTION) for (z in z0 until z0 + SECTION) for (x in x0 until x0 + SECTION) {
        val state = paste?.read(x, y, z)
        val type = if (state != null) paste.material(state) else world.getBlockAt(x, y, z).type
        if (!type.isFireBlock()) continue
        val block = world.getBlockAt(x, y, z)
        if (block.keepsFire()) continue
        val flame: BlockShape = block.toShape()
        block.paint(airBlockData())
        out(StructureStep.SetBlock(block.toBlockPos(), AIR, flame))
        burned = true
    }
    return burned
}
