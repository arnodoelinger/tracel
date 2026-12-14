package com.tracel.engine.rollback.journal

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.rollback.apply.RollbackExecutor
import com.tracel.engine.rollback.isSet
import com.tracel.engine.rollback.journal.crash.CrashPoint
import com.tracel.engine.rollback.journal.support.SparseSteps
import com.tracel.engine.rollback.lease.Lease
import com.tracel.engine.rollback.lease.Leases
import com.tracel.engine.rollback.plan.RollbackPlan
import com.tracel.engine.rollback.plan.RollbackTarget
import com.tracel.engine.rollback.plan.step.RollbackStep
import com.tracel.engine.rollback.setBit
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.transaction.TxnId

/**
 * Runs a [RollbackPlan] in batches and records completed steps in the [Journal].
 *
 * Completed steps are skipped when a job resumes after a crash. The final journal entry marks
 * the rollback as released.
 */
@RunsOn(ThreadContext.STORAGE)
public class JournalExecutor(
    private val executor: RollbackExecutor,
    private val journal: Journal,
    private val leases: Leases,
    private val nextTxnId: suspend () -> TxnId,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
) {
    /**
     * Executes the rollback plan in batches and records completed steps in the journal.
     */
    public suspend fun execute(
        lease: Lease,
        plan: RollbackPlan,
        target: RollbackTarget,
        crashPoint: CrashPoint = CrashPoint.None,
    ) {
        require(lease.lotIds.containsAll(plan.touchedLots)) {
            "Lease held by job ${lease.job} does not cover every lot this plan touches."
        }
        val job = lease.job

        // The lease comes back on every path a caller can recover from. A step
        // that threw used to leave the lots reserved to a job that was no longer
        // running, and nothing could touch them again until a restart.
        leases.holdingFor(job) {
            val n = plan.steps.size
            val done = journal.completed(job, n + 1)
            if (done.size == n + 1) return@holdingFor

            val words = LongArray((n + 64) ushr 6)
            for (index in done) {
                if (index in 0..n) setBit(words, index)
            }

            // A crash point is asking to be interrupted between two specific steps, which a batch
            // would swallow.
            if (crashPoint != CrashPoint.None) {
                runOneByOne(job, plan, target, crashPoint, words, n, n)
                return@holdingFor
            }

            runBatches(job, plan, target, words, direct = done.isEmpty())

            if (n == 0 && !isSet(words, n)) {
                executor.atomically {
                    crashPoint.checkBefore(n)
                    executor.release(job, plan, target, nextTxnId())
                    journal.markCompleted(job, n)
                }
            }
        }
    }

    private suspend fun runBatches(
        job: RollbackJobId,
        plan: RollbackPlan,
        target: RollbackTarget,
        words: LongArray,
        direct: Boolean,
    ) {
        val n = plan.steps.size
        // The unit below holds the storage lock start to end; what it only reads is read before it opens
        executor.prefetch(plan.steps)

        // One unit for every batch: a capture landing between two of them strands a half-applied job
        executor.atomically {
            var from = 0
            while (from < n) {
                val until = minOf(from + batchSize, n)
                var index = from
                while (index < until && isSet(words, index)) index++
                val needRelease = until == n && !isSet(words, n)
                if (index < until || needRelease) {
                    executor.atomically {
                        if (index < until) applyBatch(job, plan, target, words, from, until, direct)
                        if (needRelease) {
                            if (!direct) executor.release(job, plan, target, nextTxnId())
                            journal.markCompleted(job, n)
                            setBit(words, n)
                        }
                    }
                }
                from = until
            }
        }
    }

    private suspend fun applyBatch(
        job: RollbackJobId,
        plan: RollbackPlan,
        target: RollbackTarget,
        words: LongArray,
        from: Int,
        until: Int,
        direct: Boolean,
    ) {
        executor.applyAll(
            job,
            pendingSlice(plan.steps, words, from, until),
            nextTxnId(),
            nextTxn = nextTxnId,
            plan = if (direct) plan else null,
            target = if (direct) target else null,
        )
        journal.markCompleted(job, from, until)
        for (marked in from until until) setBit(words, marked)
    }

    private suspend fun runOneByOne(
        job: RollbackJobId,
        plan: RollbackPlan,
        target: RollbackTarget,
        crashPoint: CrashPoint,
        words: LongArray,
        n: Int,
        releaseIndex: Int,
    ) {
        var index = 0
        while (index < n) {
            if (!isSet(words, index)) {
                executor.atomically {
                    crashPoint.checkBefore(index)
                    executor.apply(job, plan.steps[index], nextTxnId())
                    journal.markCompleted(job, index)
                    setBit(words, index)
                }
            }
            index++
        }
        if (!isSet(words, releaseIndex)) {
            executor.atomically {
                crashPoint.checkBefore(releaseIndex)
                executor.release(job, plan, target, nextTxnId())
                journal.markCompleted(job, releaseIndex)
            }
        }
    }

    companion {
        private const val DEFAULT_BATCH_SIZE = 4096

        private fun pendingSlice(
            steps: List<RollbackStep>,
            words: LongArray,
            from: Int,
            until: Int,
        ): List<RollbackStep> {
            var pending = 0
            var i = from
            while (i < until) {
                if (!isSet(words, i)) pending++
                i++
            }
            if (pending == 0) return emptyList()
            if (pending == until - from) return steps.subList(from, until)
            return SparseSteps(steps, words, from, until, pending)
        }
    }
}
