package com.tracel.engine.rollback.signals

import com.tracel.engine.model.rollback.Planned
import com.tracel.engine.model.rollback.RollbackResult
import com.tracel.engine.model.rollback.UndoResult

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
