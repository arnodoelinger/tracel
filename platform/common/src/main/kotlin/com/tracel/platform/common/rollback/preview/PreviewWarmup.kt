package com.tracel.platform.common.rollback.preview

import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.orLog
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.Planned
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.rollback.eachPlace
import com.tracel.engine.model.rollback.loose
import com.tracel.engine.model.rollback.packed
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.rollback.material.MaterialRestoration
import com.tracel.engine.rollback.structure.groupByTile
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.paste.PalettePaste
import com.tracel.platform.common.rollback.structure.StructureRestorer
import com.tracel.platform.common.rollback.structure.inTurns
import com.tracel.platform.common.rollback.structure.preflight
import com.tracel.platform.common.util.geometry.regionKey
import com.tracel.platform.common.util.runtime.Tried
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.minutes

private const val MAX_WARM_CHUNKS = 1_024
private val HOLD = 5.minutes

private val logger = Logger.getLogger("com.tracel.PreviewWarmup")

/**
 * Gets ready for the rollback a `#preview` is about to be followed by.
 */
public class PreviewWarmup(
    private val restorer: StructureRestorer,
    private val restoration: MaterialRestoration,
) {
    /**
     * Writes nothing and says nothing. Works out the block states the plan will write,
     * loads the chunks it touches, and holds them so the real run starts on warm ground.
     */
    public suspend fun warm(planned: Planned): Unit = rescueAll({ failure ->
        logger.failed("Preview warm-up gave up", failure, level = Level.FINE)
    }) {
        val steps = Joined.of(planned.composite.create, planned.composite.destroy)
        steps.warmShapes()
        val tiles = groupByTile(steps) { it.at }
        val held = tiles.map { it.first().at }.distinctBy { it.regionKey() }.take(MAX_WARM_CHUNKS)
            .let { chunks -> coroutineScope { chunks.map { async { restorer.hold(it) } }.awaitAll() } }.filterNotNull()
        try {
            readPass(tiles)
            warmMaterial(planned)
            if (held.isNotEmpty()) delay(HOLD)
        } finally {
            held.forEach { it.release() }
        }
    }

    private fun List<StructureStep>.warmShapes() {
        for (tile in packed()) tile.shapes.forEach(restorer::warm)
        loose().eachBlock { _, _, _, _, target, expected ->
            restorer.warm(target)
            restorer.warm(expected)
        }
    }

    private suspend fun readPass(tiles: List<List<StructureStep>>) = coroutineScope {
        for (tile in tiles) launch {
            val _ = restorer.inTurns(tile.first().at) { throttle, world ->
                runCatching { PalettePaste.tryOpen(world) }.orLog(Tried.BLOCK)
                tile.eachPlace { _, x, y, z ->
                    throttle.yieldIfSpent()
                    // Another region's cell by the time we got here: not ours to read
                    if (world.owns(x shr TILE_SHIFT, z shr TILE_SHIFT)) runCatching { world.blockAt(x, y, z).data }.orLog(Tried.BLOCK)
                }
            }
        }
    }

    private suspend fun warmMaterial(planned: Planned) {
        runCatching {
            val deltas = restoration.deltasFor(planned.composite.material, planned.target)
            restoration.preflight(deltas)
        }.onFailure {
            if (it is CancellationException) throw it
            logger.failed("Preview warm-up could not check the items", it, level = Level.FINE)
        }
    }
}
