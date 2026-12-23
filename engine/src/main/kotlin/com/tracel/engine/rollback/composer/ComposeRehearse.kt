package com.tracel.engine.rollback.composer

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.structure.fluid.writtenCells
import com.tracel.model.rollback.Joined
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.TILE_SHIFT
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.TimeSource

private const val RECENT = 5_000
private const val REACH = 2
private const val PLACES = 64
private const val DAY_MILLIS = 86_400_000L

/**
 * Plans rollbacks of recent changes and gets them ready to write, for [time],
 * and writes nothing.
 *
 * @return whether there was history enough to do it with.
 */
internal suspend fun RollbackComposer.rehearseTracked(time: Duration): Boolean {
    val recent = host.worldLog.query(LookupFilter(limit = RECENT))
    if (recent.size < RECENT) return false
    val places = recent.distinctBy { Triple(it.at.world, it.at.x shr TILE_SHIFT, it.at.z shr TILE_SHIFT) }.take(PLACES)

    val started = TimeSource.Monotonic.markNow()
    var round = 0
    while (started.elapsedNow() < time && !isRunning) {
        (val causedBy, val epochMillis, val at) = places[round % places.size]
        val tileX = at.x shr TILE_SHIFT
        val tileZ = at.z shr TILE_SHIFT
        val filter = LookupFilter(
            holders = if (round % 2 == 0) emptySet() else setOfNotNull(causedBy),
            since = epochMillis - DAY_MILLIS,
            region = LookupRegion(
                world = at.world,
                minTileX = tileX - REACH,
                maxTileX = tileX + REACH,
                minTileZ = tileZ - REACH,
                maxTileZ = tileZ + REACH,
            ),
        )
        val turn = TimeSource.Monotonic.markNow()
        (val create, val destroy) = planRollback(filter, structure = true, material = false).composite
        val steps = Joined.of(create, destroy)
        writtenCells(steps)
        structureHalf.rehearse(steps)
        host.jobs.rehearse(steps)
        round++
        delay(turn.elapsedNow())
    }
    return true
}
