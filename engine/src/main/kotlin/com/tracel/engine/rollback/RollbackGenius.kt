package com.tracel.engine.rollback

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.Recovered
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackResult
import com.tracel.model.rollback.UndoResult
import com.tracel.model.world.LookupRegion
import kotlin.time.Duration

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
     * Goes through the motions for [time] without changing anything,
     * so that the first real rollback is a fast one.
     *
     * @return `false` when there is too little history to do it with yet.
     */
    public suspend fun rehearse(time: Duration): Boolean

    /**
     * Finishes, or takes back, whatever a crash cut short. Once, before anyone asks for more.
     */
    public suspend fun recover(): List<Recovered>

    /**
     * The server has gone round saving its world once more. What was over before the last time
     * is on disk by now; with [last] nothing comes after this, and all of it counts as saved.
     */
    public suspend fun worldSaved(last: Boolean = false)

    /**
     * [by]'s most recent job that has not been undone.
     */
    public suspend fun lastUndoable(by: HolderId?): RollbackJobId?

    /**
     * Whether [job] is one of [by]'s and has not been undone yet.
     */
    public suspend fun isUndoable(by: HolderId?, job: RollbackJobId): Boolean
}

/**
 * Who hears rollbacks start and end. Must not throw, and must not keep a rollback waiting.
 */
public interface RollbackSignals {
    /**
     * [planned] is about to be applied; the number returned comes back in [finished].
     */
    public fun started(planned: Planned): Long

    /**
     * The run [started] numbered is over: [result] when it returned, `null` and [failure]
     * when it threw.
     */
    public fun finished(run: Long, planned: Planned, result: RollbackResult?, failure: Throwable?)

    /**
     * An undo returned [result].
     */
    public fun undone(result: UndoResult)
}

/**
 * [inner] with [signals] told about every apply and undo, whoever asked for it.
 */
public class SignaledRollbacks(
    private val inner: RollbackGenius,
    private val signals: RollbackSignals,
) : RollbackGenius by inner {
    override suspend fun apply(planned: Planned, strict: Boolean): RollbackResult {
        val run = signals.started(planned)
        val result = try {
            inner.apply(planned, strict)
        } catch (failure: Throwable) {
            signals.finished(run, planned, null, failure)
            throw failure
        }
        signals.finished(run, planned, result, null)
        return result
    }

    override suspend fun undo(job: RollbackJobId): UndoResult = inner.undo(job).also(signals::undone)
}
