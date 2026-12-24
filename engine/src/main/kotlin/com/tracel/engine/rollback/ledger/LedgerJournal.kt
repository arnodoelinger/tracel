package com.tracel.engine.rollback.ledger

import com.tracel.engine.model.rollback.RollbackJobId

/**
 * Durable record of which jobs have been applied to the ledger, or undone.
 *
 * It is written in the same unit as the ledger, so a job is in it whole or not at all.
 * An entry is a step number for the sake of what older versions wrote.
 */
public interface LedgerJournal {
    /**
     * Records that step [stepIndex] of [job] has finished.
     */
    public suspend fun markCompleted(job: RollbackJobId, stepIndex: Int)

    /**
     * Records that steps [from] up to, but not including, [until] have finished.
     */
    public suspend fun markCompleted(job: RollbackJobId, from: Int, until: Int) {
        for (index in from until until) markCompleted(job, index)
    }

    /**
     * Whether step [stepIndex] of [job] has finished.
     */
    public suspend fun isCompleted(job: RollbackJobId, stepIndex: Int): Boolean
}
