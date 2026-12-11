package com.tracel.engine.rollback.result.outcome

import com.tracel.model.rollback.RollbackJobId
import com.tracel.engine.rollback.result.report.RestorationReport
import com.tracel.engine.rollback.result.report.StructureReport

/**
 * Apply the outcome of rollback.
 *
 * Refusals shared with undo: [Unreachable], [Blocked].
 */
public sealed interface RollbackResult {
    public data class Done(
        val job: RollbackJobId,
        val plan: Planned,
        val structure: StructureReport,
        val material: RestorationReport,
    ) : RollbackResult

    public data object Stale : RollbackResult
}
