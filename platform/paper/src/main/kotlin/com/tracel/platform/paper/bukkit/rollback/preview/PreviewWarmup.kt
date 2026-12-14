package com.tracel.platform.paper.bukkit.rollback.preview

import com.tracel.annotations.Throttled
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.StructureStep
import com.tracel.platform.common.failure.awaitOrNull
import com.tracel.platform.common.failure.failed
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.common.failure.rescueAll
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.rollback.structure.block.PalettePaste
import com.tracel.platform.paper.bukkit.world.ownsChunkAt
import com.tracel.platform.paper.bukkit.world.releaseTicket
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.services.TracelServices
import com.tracel.platform.paper.services.monitoring.Throttle
import com.tracel.platform.paper.util.geometry.regionKey
import com.tracel.platform.paper.util.runtime.Tried
import kotlinx.coroutines.*
import org.bukkit.World
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds

private const val MAX_WARM_CHUNKS = 1_024
private const val HOLD_MILLIS = 300_000L

private val logger = Logger.getLogger("TracelPreviewWarmup")

/**
 * Quietly get ready for the rollback a `#preview` is about to be followed by.
 *
 * Writes nothing and says nothing. Parses the block states the plan will write,
 * builds the fluid tables, loads the chunks it touches, and pins them for [HOLD_MILLIS]
 * so the real run starts on warm ground.
 */
internal suspend fun warmForPreview(services: TracelServices, planned: Planned) {
    rescueAll({ failure ->
        logger.failed("Preview warm-up gave up", failure, level = Level.FINE)
    }) {
        services.warmRollback()
        val steps = planned.composite.create + planned.composite.destroy
        for (step in steps) {
            if (step is StructureStep.SetBlock) {
                BlockDataCache.of(step.target.data)
                BlockDataCache.of(step.expected.data)
            }
        }

        val byWorld = steps.groupBy { it.at.world }
        val pinned = ArrayList<Triple<World, Int, Int>>()
        var budget = MAX_WARM_CHUNKS
        coroutineScope {
            for ([id, group] in byWorld) {
                val world = worldOf(id) ?: continue
                val chunks = group.mapTo(LinkedHashSet()) { (it.at.x shr 4) to (it.at.z shr 4) }.take(budget)
                budget -= chunks.size
                chunks.map { [cx, cz] ->
                    async {
                        val loaded = world.getChunkAtAsync(cx, cz).awaitOrNull() != null
                        if (loaded && runCatching { world.addPluginChunkTicket(cx, cz, services.plugin) }.getOrDefault(
                                false
                            )
                        ) {
                            synchronized(pinned) { pinned += Triple(world, cx, cz) }
                        }
                    }
                }.awaitAll()
            }
        }

        readPass(services, steps)
        warmMaterial(services, planned)

        if (pinned.isEmpty()) return@rescueAll
        try {
            delay(HOLD_MILLIS.milliseconds)
        } finally {
            for ([world, cx, cz] in pinned) world.releaseTicket(cx, cz, services.plugin)
        }
    }
}

private suspend fun readPass(
    services: TracelServices,
    steps: List<StructureStep>,
) = coroutineScope {
    for ([id, group] in steps.groupBy { it.at.world }) {
        val world = worldOf(id) ?: continue
        (val x, val y, val z) = group.first().at
        launch {
            withContext(services.schedulers.region(HolderId.Block(id, x, y, z))) {
                runCatching { PalettePaste.tryOpen(world) }.orLog(Tried.BLOCK)
            }
        }
    }
    for (cell in steps.groupBy { it.at.regionKey() }.values) launch { readCell(cell.first().at, services, cell) }
}

@Throttled
internal suspend fun readCell(throttle: Throttle, world: World, services: TracelServices, cell: List<StructureStep>) {
    for (step in cell) {
        throttle.yieldIfSpent()
        // Another region's cell by the time we got here: not ours to read
        if (!ownsChunkAt(world, step.at.x, step.at.z)) continue
        runCatching { world.getBlockAt(step.at.x, step.at.y, step.at.z).type }.orLog(Tried.BLOCK)
    }
}

private suspend fun warmMaterial(services: TracelServices, planned: Planned) {
    runCatching {
        val deltas = services.restoring.material.deltasFor(planned.composite.material, planned.target)
        services.restoring.material.preflight(deltas)
    }.onFailure {
        if (it is CancellationException) throw it
        logger.failed("Preview warm-up could not check the items", it, level = Level.FINE)
    }
}
