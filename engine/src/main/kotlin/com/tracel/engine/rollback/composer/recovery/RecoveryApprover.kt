package com.tracel.engine.rollback.composer.recovery

import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.Recovered
import com.tracel.engine.model.rollback.Refused
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.UndoResult
import com.tracel.engine.rollback.approval.Applier
import com.tracel.engine.rollback.approval.Approver
import com.tracel.engine.rollback.composer.writing.OrderGate
import com.tracel.engine.rollback.job.RollbackProgress
import com.tracel.engine.rollback.job.RollbackStatus
import com.tracel.engine.rollback.ledger.apply.RollbackLedger
import com.tracel.engine.rollback.structure.Structures
import com.tracel.engine.rollback.structure.structure

/**
 * Finds out what a crash left of a job, and whether anything can be done about it yet.
 */
internal class RecoveryApprover(
    private val structure: Structures,
    private val ledger: RollbackLedger,
    private val progress: RollbackProgress,
    private val planner: RecoveryPlanner,
    private val gate: OrderGate,
    private val undo: suspend (RollbackJobId) -> UndoResult,
) : Approver<Map.Entry<RollbackJobId, RollbackStatus>, RecoveryOrder, Recovered> {
    override suspend fun approve(
        asked: Map.Entry<RollbackJobId, RollbackStatus>,
        applier: Applier<RecoveryOrder, Recovered>,
    ): Recovered {
        val [id, writtenDown] = asked
        val job = progress.find(id) ?: return forget(id)
        if (structure.preflight(Joined.of(job.create, job.destroy)) is Refused) {
            return Recovered(job.id, Recovered.End.WAITS, job.by)
        }
        val status = reached(job, writtenDown)
        if (status == RollbackStatus.UNDOING && !undoMoved(job)) return undoFromStart(job)

        val order = planner.plan(job, status)
        return gate.holding(order) { applier.apply(order) }
    }

    private suspend fun reached(job: RollbackJobRecord, status: RollbackStatus): RollbackStatus =
        if (status == RollbackStatus.READY && !ledger.applied(job.id, job.plan)) RollbackStatus.BEGUN else status

    private suspend fun undoMoved(job: RollbackJobRecord): Boolean = progress.ledgerBack(job.id) || job.plan.steps.isEmpty()

    private suspend fun undoFromStart(job: RollbackJobRecord): Recovered {
        val end = when (undo(job.id)) {
            is UndoResult.Done, UndoResult.AlreadyUndone, UndoResult.NotFound -> Recovered.End.UNDONE
            else -> Recovered.End.WAITS
        }
        return Recovered(job.id, end, job.by)
    }

    private suspend fun forget(id: RollbackJobId): Recovered {
        progress.forget(id)
        return Recovered(id, Recovered.End.TAKEN_BACK, by = null)
    }
}
