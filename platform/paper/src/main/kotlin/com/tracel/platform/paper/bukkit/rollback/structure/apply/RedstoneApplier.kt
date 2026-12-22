package com.tracel.platform.paper.bukkit.rollback.structure.apply

import com.tracel.annotations.Throttled
import com.tracel.api.Unstable
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.parts
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.packCell
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.world.ownsChunkAt
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.platform.paper.services.monitoring.Throttle
import com.tracel.platform.paper.util.geometry.regionKey
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.AnaloguePowerable
import org.bukkit.block.data.Lightable
import org.bukkit.block.data.Powerable
import org.bukkit.block.data.type.*

private val NEIGHBOURS = listOf(
    BlockFace.UP,
    BlockFace.DOWN,
    BlockFace.NORTH,
    BlockFace.SOUTH,
    BlockFace.EAST,
    BlockFace.WEST,
)

/**
 * Update redstone around what the restore wrote with physics off.
 */
@Unstable
internal suspend fun StructureRestorer.wakeRedstoneAt(positions: Sequence<BlockPos>) {
    val distinct = positions.distinct().toList()
    if (distinct.isEmpty()) return
    coroutineScope {
        distinct.groupBy { it.regionKey() }.values.map { group -> async { wakeRedstoneGroup(group.first(), group) } }.awaitAll()
    }
}

@Throttled
internal suspend fun StructureRestorer.wakeRedstoneGroup(throttle: Throttle, world: World, group: List<BlockPos>) {
    val done = HashSet<Long>(group.size * 4)
    for (pos in group) {
        throttle.yieldIfSpent()
        if (ownsChunkAt(world, pos.x, pos.z)) {
            wake(world, pos, done)
        } else {
            throttle.elsewhere(
                services.schedulers.region(HolderId.Block(pos.world, pos.x, pos.y, pos.z)),
                pos.x shr 4,
                pos.z shr 4,
            ) { wake(world, pos, done) }
        }
    }
}

/**
 * Redstone cells.
 */
internal fun List<StructureStep>.redstoneCells(): Sequence<BlockPos> = parts().asSequence()
    .filter { it !is PackedBlocks || it.targetShapes().any(::isRedstone) }
    .flatten()
    .filterIsInstance<StructureStep.SetBlock>()
    .filter { isRedstone(it.target) }
    .map { it.at }

private fun isRedstone(shape: BlockShape): Boolean = when (BlockDataCache.of(shape.data)) {
    is Powerable, is AnaloguePowerable, is Lightable -> true
    else -> false
}

private fun wake(world: World, pos: BlockPos, done: MutableSet<Long>) {
    if (!done.add(packCell(pos.x, pos.y, pos.z))) return
    val block = world.getBlockAt(pos.x, pos.y, pos.z)
    wakeIfRedstone(block)
}

private fun besideTnt(block: Block): Boolean =
    NEIGHBOURS.any { runCatching { block.getRelative(it).type == Material.TNT }.getOrDefault(false) }

private fun wakeIfRedstone(block: Block) {
    val data = block.blockData
    if (data is Switch || data is Observer || data is Lectern || data is Tripwire || data is TripwireHook) return
    if (block.type.name.endsWith("_PRESSURE_PLATE")) return
    if (besideTnt(block)) return
    when (data) {
        is Powerable -> {
            val target = data.isPowered
            data.isPowered = !target
            block.setBlockData(data, false)
            data.isPowered = target
            block.setBlockData(data, true)
        }

        is AnaloguePowerable -> {
            val target = data.power
            data.power = if (target == 0) 1 else 0
            block.setBlockData(data, false)
            data.power = target
            block.setBlockData(data, true)
        }

        is Lightable -> {
            val target = data.isLit
            data.isLit = !target
            block.setBlockData(data, false)
            data.isLit = target
            block.setBlockData(data, true)
        }
        else -> Unit
    }
}
