package com.tracel.engine.rollback.composer.undo

import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.UndoResult
import com.tracel.engine.rollback.approval.Applier
import com.tracel.engine.rollback.approval.Approver
import com.tracel.engine.rollback.composer.history.NewerJobs
import com.tracel.engine.rollback.composer.writing.OrderGate
import com.tracel.engine.rollback.job.PlanningPart
import com.tracel.engine.rollback.job.RollbackProgress
import com.tracel.engine.rollback.job.RollbackTracker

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
        val tracker = RollbackTracker.here()
        tracker?.route(listOf(PlanningPart.HISTORY, PlanningPart.BLOCKS, PlanningPart.ITEMS))
        tracker?.enter(PlanningPart.HISTORY)
        val job = progress.find(asked) ?: return UndoResult.NotFound
        if (!progress.isUndoable(asked)) return UndoResult.AlreadyUndone

        tracker?.enter(PlanningPart.BLOCKS)
        val first = newer.overlapping(job)
        if (first.isNotEmpty()) return UndoResult.OutOfOrder(asked, first)

        tracker?.enter(PlanningPart.ITEMS)
        val order = UndoOrder(job, planner.plan(job))
        return gate.refusal(order) ?: gate.holding(order) { applier.apply(order) }
    }
}
