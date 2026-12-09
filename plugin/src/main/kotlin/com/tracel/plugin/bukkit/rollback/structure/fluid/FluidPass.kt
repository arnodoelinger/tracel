
package com.tracel.plugin.bukkit.rollback.structure.fluid

import com.tracel.engine.log.lookup.LookupRegion
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.engine.rollback.structure.space.groupByTile
import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos
import com.tracel.model.world.packCell
import com.tracel.plugin.bukkit.block.holdsFreeFluid
import com.tracel.plugin.bukkit.world.worldOf
import com.tracel.plugin.rollback.structure.StructureRestorer
import com.tracel.plugin.rollback.structure.claim
import com.tracel.plugin.services.monitoring.throttled
import com.tracel.plugin.util.collection.LongHashSet
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Wakes the fluids in and around everything a job wrote, once per region, after the freeze is off.
 */
internal suspend fun StructureRestorer.settleWritten(written: List<StructureStep>, asItStood: LookupRegion?) {
    val blocks = written.filterIsInstance<StructureStep.SetBlock>()
    if (blocks.isEmpty()) return
    val footprint = HashMap<com.tracel.model.world.WorldId, LongHashSet>()
    for (step in blocks) {
        (val world, val x, val y, val z) = step.at
        footprint.getOrPut(world) { LongHashSet(blocks.size) } += packCell(x, y, z)
    }
    val groups = groupByTile(blocks) { it.at }
    val claimed = AtomicIntegerArray(groups.size)

    coroutineScope {
        groups.indices.map { index ->
            async {
                (val world1 = world, val x, val y, val z) = groups[index].first().at

                withContext(services.schedulers.region(HolderId.Block(world1, x, y, z))) {
                    val world = worldOf(world1) ?: return@withContext
                    val mine = claim(index, groups, claimed)
                    if (mine.isEmpty()) return@withContext
                    val cells = footprint.getValue(world1)
                    val ownership = ChunkOwnershipCache(world)
                    val afterHop: () -> Unit = ownership::clear

                    services.governor.throttled(world, x shr 4, z shr 4) { throttle ->
                        wakeFluids(
                            world = world,
                            steps = mine,
                            footprint = cells,
                            asItStood = asItStood,
                            owns = ownership,
                            throttle = throttle,
                            afterHop = afterHop,
                        )
                    }
                }
            }
        }.awaitAll()
    }
}

/**
 * One fluid tick for each of [cells] the freeze stopped mid-move, on the region that owns it, flag down.
 */

internal suspend fun StructureRestorer.wakeCells(cells: List<BlockPos>) {
    if (cells.isEmpty()) return

    coroutineScope {
        groupByTile(cells) { it }.map { group ->
            async {
                (val world1 = world, val x, val y, val z) = group.first()
                withContext(services.schedulers.region(HolderId.Block(world1, x, y, z))) {
                    val world = worldOf(world1) ?: return@withContext
                    if (!world.isChunkLoaded(x shr 4, z shr 4)) return@withContext
                    services.governor.throttled(world, x shr 4, z shr 4) { throttle ->
                        for ((val x1 = x, val y1 = y, val z1 = z) in group) {
                            throttle.yieldIfSpent()
                            val block = world.getBlockAt(x1, y1, z1)
                            if (!block.holdsFreeFluid()) continue

                            try {
                                block.fluidTick()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
            }
        }.awaitAll()
    }
}
