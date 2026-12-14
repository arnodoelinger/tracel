package com.tracel.engine.rollback.result.outcome

import com.tracel.engine.rollback.involution.plan.InvolutionStep
import com.tracel.model.rollback.RollbackJobId
import com.tracel.engine.rollback.result.report.RestorationReport
import com.tracel.engine.rollback.result.report.StructureReport

/**
 * Undo outcome. Refusals shared with apply: [Unreachable], [Blocked].
 */
public sealed interface UndoResult {
    public data class Done(
        val job: RollbackJobId,
        val structure: StructureReport,
        val material: RestorationReport,
        val steps: List<InvolutionStep>,
    ) : UndoResult

    public data object NotFound : UndoResult

    public data object AlreadyUndone : UndoResult

    public data class OutOfOrder(val job: RollbackJobId, val newer: List<RollbackJobId>) : UndoResult

    public data class Failed(val reason: String) : UndoResult
}
