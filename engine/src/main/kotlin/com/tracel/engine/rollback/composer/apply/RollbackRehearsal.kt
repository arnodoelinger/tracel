package com.tracel.engine.rollback.composer.apply

import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.rollback.composer.planning.RollbackPlanning
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.job.RollbackSlot
import com.tracel.engine.rollback.structure.Structures
import com.tracel.engine.rollback.structure.fluid.writtenCells
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.TimeSource

private const val RECENT = 5_000
private const val REACH = 2
private const val PLACES = 64
private const val DAY_MILLIS = 86_400_000L

/**
 * Goes through the motions of a rollback and writes nothing, so that the first real one is a fast one.
 */
internal class RollbackRehearsal(
    private val planning: RollbackPlanning,
    private val worldLog: WorldLog,
    private val structure: Structures,
    private val jobs: RollbackJobs,
    private val slot: RollbackSlot,
) {
    /**
     * Plans rollbacks of recent changes and gets them ready to write, for [time].
     *
     * @return whether there was history enough to do it with.
     */
    suspend fun run(time: Duration): Boolean {
        val recent = worldLog.query(LookupFilter(limit = RECENT))
        if (recent.size < RECENT) return false
        val places = recent.distinctBy { Triple(it.at.world, it.at.x shr TILE_SHIFT, it.at.z shr TILE_SHIFT) }.take(PLACES)

        val started = TimeSource.Monotonic.markNow()
        var round = 0
        while (started.elapsedNow() < time && !slot.isBusy) {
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
            (val create, val destroy) = planning.plan(filter, structure = true, material = false).composite
            val steps = Joined.of(create, destroy)
            writtenCells(steps)
            structure.rehearse(steps)
            jobs.rehearse(steps)
            round++
            delay(turn.elapsedNow())
        }
        return true
    }
}
