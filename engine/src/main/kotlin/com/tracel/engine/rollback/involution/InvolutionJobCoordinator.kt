package com.tracel.engine.rollback.involution

import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.rollback.job.RollbackJobRepository
import com.tracel.engine.rollback.journal.Journal
import com.tracel.engine.rollback.lease.Leases
import com.tracel.model.rollback.InvolutionOutcome
import com.tracel.model.rollback.LeaseAcquisition
import com.tracel.model.rollback.RollbackJobId

/**
 * Undoes an applied job in the ledger.
 *
 * Does not replan-and-compare; the recorded plan is the truth.
 */
public class InvolutionJobCoordinator(
    private val jobs: RollbackJobRepository,
    private val ledger: LotRepository,
    private val leases: Leases,
    private val journal: Journal,
    private val executor: InvolutionExecutor,
) {
    public suspend fun undo(job: RollbackJobId): InvolutionOutcome {
        val record = jobs.find(job) ?: return InvolutionOutcome.NotFound
        val acquisition = leases.acquire(job, record.plan.touchedLots)
        if (acquisition is LeaseAcquisition.Denied) return InvolutionOutcome.Blocked(acquisition.conflicts)

        return leases.holdingFor(job) {
            // The caller must not give the items out a second time
            if (journal.isCompleted(job, FIRST_STEP)) return@holdingFor InvolutionOutcome.AlreadyUndone

            val steps = InvolutionPlanner(ledger).plan(record)
            executor.execute(job, steps)
            InvolutionOutcome.Undone(steps)
        }
    }

    companion {
        private const val FIRST_STEP = 0
    }
}
