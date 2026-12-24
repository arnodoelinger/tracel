package com.tracel.platform.paper.bukkit.rollback.structure.group

import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.rollback.parts
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.rollback.structure.block.paint
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Chest

/**
 * Unpair orphaned chests.
 */
internal suspend fun unpairOrphanedChests(world: World, applied: List<StructureStep>, pause: suspend () -> Unit = {}) {
    for (part in applied.parts()) {
        pause()
        if (part is PackedBlocks && part.expectedShapes().none { BlockDataCache.of(it.data) is Chest }) continue
        part.eachBlock { _, x, y, z, target, expected ->
            pause()
            val was = BlockDataCache.of(expected.data) as? Chest ?: return@eachBlock
            if (was.type == Chest.Type.SINGLE || BlockDataCache.of(target.data) is Chest) return@eachBlock
            val towards = if (was.type == Chest.Type.LEFT) was.facing.clockwise() else was.facing.counterClockwise()
            val partner = world.getBlockAt(x + towards.modX, y, z + towards.modZ)
            val data = partner.blockData as? Chest ?: return@eachBlock
            if (data.type == Chest.Type.SINGLE || data.facing != was.facing) return@eachBlock
            data.type = Chest.Type.SINGLE
            partner.paint(data)
        }
    }
}

private fun BlockFace.clockwise(): BlockFace = when (this) {
    BlockFace.NORTH -> BlockFace.EAST
    BlockFace.EAST -> BlockFace.SOUTH
    BlockFace.SOUTH -> BlockFace.WEST
    else -> BlockFace.NORTH
}

private fun BlockFace.counterClockwise(): BlockFace = when (this) {
    BlockFace.NORTH -> BlockFace.WEST
    BlockFace.WEST -> BlockFace.SOUTH
    BlockFace.SOUTH -> BlockFace.EAST
    else -> BlockFace.NORTH
}
