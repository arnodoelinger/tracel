package com.tracel.engine.rollback

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.rollback.Planned
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackResult
import com.tracel.engine.model.rollback.UndoResult
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.rollback.composer.recovery.Recovery
import com.tracel.engine.rollback.job.RollbackSlot
import kotlin.time.Duration

/**
 * What commands talk to.
 *
 * - [plan] reads
 * - [apply] writes
 * - [undo] takes a job back
 * - [recovery] looks after a restart
 *
 * Whoever plans, applies or undoes holds the [slot] for as long as it takes.
 */
public interface RollbackFeature {
    public val slot: RollbackSlot
    public val recovery: Recovery

    /**
     * Plan only.
     */
    public suspend fun plan(
        filter: LookupFilter,
        structure: Boolean = true,
        material: Boolean = true,
        beyondHistory: Boolean = false,
    ): Planned

    /**
     * Holds every fluid in [region] still while [work] plans and applies there,
     * so what the log says when the plan is made is what the world still holds
     * when it is written.
     */
    public suspend fun <T> holdingStill(region: LookupRegion?, work: suspend () -> T): T

    /**
     * Preflight then apply. [strict]: skip cells the world has moved on from.
     */
    public suspend fun apply(planned: Planned, strict: Boolean = false): RollbackResult

    /**
     * Mirror of apply: put-back structure, material, take-away last.
     */
    public suspend fun undo(job: RollbackJobId): UndoResult

    /**
     * Goes through the motions for [time] without changing anything,
     * so that the first real rollback is a fast one.
     *
     * @return `false` when there is too little history to do it with yet.
     */
    public suspend fun rehearse(time: Duration): Boolean
}
