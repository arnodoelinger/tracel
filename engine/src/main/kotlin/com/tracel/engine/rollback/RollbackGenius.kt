package com.tracel.engine.rollback

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.log.lookup.LookupRegion
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.RollbackJobId
import com.tracel.engine.rollback.result.outcome.Planned
import com.tracel.engine.rollback.result.outcome.RollbackResult
import com.tracel.engine.rollback.result.outcome.UndoResult

/**
 * What commands talk to.
 *
 * - [plan] reads
 * - [apply] writes
 * - [undo] takes a job back.
 */
public interface RollbackGenius {
    /**
     * Takes the one rollback-or-undo slot for everything from planning to the report.
     * Checking [isRunning] and then launching let two admins a second apart both through.
     *
     * @return `false` when another one holds it.
     */
    public fun claimGate(): Boolean

    /**
     * Hands the slot [claimGate] took back.
     */
    public fun releaseGate()

    public val isRunning: Boolean

    public val activeRollbacks: List<Long> get() = emptyList()

    /**
     * Plan only.
     */
    public suspend fun plan(
        filter: LookupFilter,
        structure: Boolean = true,
        material: Boolean = true,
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
     * [by]'s most recent job that has not been undone.
     */
    public suspend fun lastUndoable(by: HolderId?): RollbackJobId?

    /**
     * Whether [job] is one of [by]'s and has not been undone yet.
     */
    public suspend fun isUndoable(by: HolderId?, job: RollbackJobId): Boolean
}
