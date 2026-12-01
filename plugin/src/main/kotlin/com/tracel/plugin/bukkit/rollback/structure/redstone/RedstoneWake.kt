package com.tracel.plugin.bukkit.rollback.structure.redstone

import com.tracel.annotations.Unstable
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos
import com.tracel.model.world.packCell
import com.tracel.plugin.bukkit.block.BlockDataCache
import com.tracel.plugin.bukkit.world.ownsChunkAt
import com.tracel.plugin.bukkit.world.worldOf
import com.tracel.plugin.rollback.structure.StructureRestorer
import com.tracel.plugin.services.monitoring.throttled
import com.tracel.plugin.util.geometry.regionKey
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.AnaloguePowerable
import org.bukkit.block.data.Lightable
import org.bukkit.block.data.Powerable
import org.bukkit.block.data.type.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** Update redstone around what the restore wrote with physics off. */
@Unstable
internal suspend fun StructureRestorer.wakeRedstoneAt(positions: Sequence<BlockPos>) {
    val distinct = positions.distinct().toList()
    if (distinct.isEmpty()) return
    coroutineScope {
        distinct.groupBy { it.regionKey() }.values.map { group ->
            async {
                val anchor = group.first()
                withContext(services.schedulers.region(HolderId.Block(anchor.world, anchor.x, anchor.y, anchor.z))) {
                    val world = worldOf(anchor.world) ?: return@withContext
                    val done = HashSet<Long>(group.size * 4)

                    services.governor.throttled(world, anchor.x shr 4, anchor.z shr 4) { throttle ->
                        for (pos in group) {
                            throttle.yieldIfSpent()
                            if (ownsChunkAt(world, pos.x, pos.z)) {
                                wake(world, pos, done)
                            } else {
                                withContext(
                                    services.schedulers.region(
                                        HolderId.Block(
                                            pos.world,
                                            pos.x,
                                            pos.y,
                                            pos.z
                                        )
                                    )
                                ) {
                                    wake(world, pos, done)
                                }
                            }
                        }
                    }
                }
            }
        }.awaitAll()
    }
}

/** Redstone cells. */
internal fun Iterable<StructureStep>.redstoneCells(): Sequence<BlockPos> = asSequence()
    .filterIsInstance<StructureStep.SetBlock>()
    .filter { step ->
        when (BlockDataCache.of(step.target.data)) {
            is Powerable, is AnaloguePowerable, is Lightable -> true
            else -> false
        }
    }
    .map { it.at }

private fun wake(world: World, pos: BlockPos, done: MutableSet<Long>) {
    if (!done.add(packCell(pos.x, pos.y, pos.z))) return
    val block = world.getBlockAt(pos.x, pos.y, pos.z)
    wakeIfRedstone(block)
}

private val NEIGHBOURS = listOf(
    BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST,
)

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
