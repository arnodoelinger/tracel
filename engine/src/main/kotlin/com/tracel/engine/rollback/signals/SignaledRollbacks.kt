package com.tracel.engine.rollback.signals

import com.tracel.engine.rollback.RollbackFeature
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackResult
import com.tracel.model.rollback.UndoResult

/**
 * [inner] with [signals] told about every apply and undo, whoever asked for it.
 */
public class SignaledRollbacks(
    private val inner: RollbackFeature,
    private val signals: RollbackSignals,
) : RollbackFeature by inner {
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
