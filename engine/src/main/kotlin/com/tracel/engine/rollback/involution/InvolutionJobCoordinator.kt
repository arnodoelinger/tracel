package com.tracel.engine.rollback.involution

import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.rollback.involution.apply.InvolutionExecutor
import com.tracel.engine.rollback.involution.plan.InvolutionPlanner
import com.tracel.engine.rollback.involution.plan.InvolutionStep
import com.tracel.engine.rollback.doneBits
import com.tracel.engine.rollback.job.record.RollbackJobRepository
import com.tracel.engine.rollback.journal.Journal
import com.tracel.engine.rollback.journal.crash.CrashPoint
import com.tracel.engine.rollback.lease.Lease
import com.tracel.engine.rollback.lease.Leases
import com.tracel.engine.rollback.lease.acquisition.LeaseAcquisition
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.transaction.TxnId
import java.util.BitSet

/**
 * Journaled undo of an applied job.
 *
 * Does not replan-and-compare; the recorded plan is the truth.
 */
public class InvolutionJobCoordinator(
    private val jobs: RollbackJobRepository,
    private val repo: LotRepository,
    private val leases: Leases,
    private val executor: InvolutionExecutor,
    private val journal: Journal,
    private val nextTxnId: suspend () -> TxnId,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
) {
    /**
     * Journaled undo of an applied job.
     *
     * Does not replan-and-compare; the recorded plan is the truth.
     */
    public suspend fun undo(
        job: RollbackJobId,
        crashPoint: CrashPoint = CrashPoint.crashPoint,
    ): InvolutionOutcome {
        val record = jobs.find(job) ?: return InvolutionOutcome.NotFound

        val lease = when (val acquisition = leases.acquire(job, record.plan.touchedLots)) {
            is LeaseAcquisition.Denied -> return InvolutionOutcome.Blocked(acquisition.conflicts)
            is LeaseAcquisition.Granted -> acquisition.lease
        }

        // holdingFor must wrap the rest
        return leases.holdingFor(job) {
            val resuming = journal.completed(job, Int.MAX_VALUE).isNotEmpty()
            val steps = InvolutionPlanner(repo).plan(record, resuming)
            val n = steps.size
            if (n == 0) {
                val prior = journal.completed(job, 1)
                return@holdingFor if (prior.isNotEmpty()) {
                    InvolutionOutcome.AlreadyUndone(steps)
                } else {
                    InvolutionOutcome.Undone(steps)
                }
            }

            val completed = journal.completed(job, n)
            // Journal is idempotent; physical restore is not. AlreadyUndone means "do not give items again!".
            if (completed.size == n) return@holdingFor InvolutionOutcome.AlreadyUndone(steps)

            val done = doneBits(completed, n)

            // Only leftover steps: a resume already spent journaled withdrawals; re-checking those fails a half-done job
            executor.checkSatisfiable(steps.filterIndexed { index, _ -> !done[index] })

            val stride = if (crashPoint == CrashPoint.crashPoint) batchSize else 1

            // One unit for the whole undo, as a rollback's journal run is: a failure after the first batch
            // left the ledger half-undone while the world was put back untouched.
            if (crashPoint == CrashPoint.crashPoint) {
                executor.atomically { runSteps(lease, steps, done, stride, crashPoint, job) }
            } else {
                runSteps(lease, steps, done, stride, crashPoint, job)
            }

            InvolutionOutcome.Undone(steps)
        }
    }

    private suspend fun runSteps(
        lease: Lease,
        steps: List<InvolutionStep>,
        done: BitSet,
        stride: Int,
        crashPoint: CrashPoint,
        job: RollbackJobId,
    ) {
        var from = 0
        while (from < steps.size) {
            val until = minOf(from + stride, steps.size)
            val first = done.nextClearBit(from)
            if (first < until) executor.atomically {
                for (index in first until until) {
                    if (done[index]) continue
                    crashPoint.checkBefore(index)
                    executor.apply(lease, steps[index], nextTxnId())
                    journal.markCompleted(job, index)
                    done.set(index)
                }
            }
            from = until
        }
    }

    companion {
        private const val DEFAULT_BATCH_SIZE = 4096
    }
}
