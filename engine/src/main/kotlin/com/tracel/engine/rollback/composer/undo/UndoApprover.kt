package com.tracel.engine.rollback.composer.undo

import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.UndoResult
import com.tracel.engine.rollback.approval.Applier
import com.tracel.engine.rollback.approval.Approver
import com.tracel.engine.rollback.composer.history.NewerJobs
import com.tracel.engine.rollback.composer.writing.OrderGate
import com.tracel.engine.rollback.job.RollbackProgress

/**
 * Decides whether a job may be taken back: nothing newer rests on it,
 * both halves have a say, its holders are frozen.
 */
internal class UndoApprover(
    private val gate: OrderGate,
    private val planner: UndoPlanner,
    private val newer: NewerJobs,
    private val progress: RollbackProgress,
) : Approver<RollbackJobId, UndoOrder, UndoResult> {
    override suspend fun approve(asked: RollbackJobId, applier: Applier<UndoOrder, UndoResult>): UndoResult {
        val job = progress.find(asked) ?: return UndoResult.NotFound
        if (!progress.isUndoable(asked)) return UndoResult.AlreadyUndone

        val first = newer.overlapping(job)
        if (first.isNotEmpty()) return UndoResult.OutOfOrder(asked, first)

        val order = UndoOrder(job, planner.plan(job))
        return gate.refusal(order) ?: gate.holding(order) { applier.apply(order) }
    }
}
