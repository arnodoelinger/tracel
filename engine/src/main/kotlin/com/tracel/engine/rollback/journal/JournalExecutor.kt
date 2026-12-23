package com.tracel.engine.rollback.journal

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.rollback.apply.RollbackExecutor
import com.tracel.engine.rollback.doneBits
import com.tracel.engine.rollback.lease.Leases
import com.tracel.model.rollback.Lease
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackPlan
import com.tracel.model.rollback.RollbackStep
import com.tracel.model.rollback.RollbackTarget
import com.tracel.model.transaction.TxnId
import java.util.BitSet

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
     * Whether every step of [plan] was done, the release included.
     */
    public suspend fun finished(job: RollbackJobId, plan: RollbackPlan): Boolean =
        plan.steps.isEmpty() || journal.isCompleted(job, plan.steps.size)

    /**
     * Executes the rollback plan in batches and records completed steps in the journal.
     */
    public suspend fun execute(
        lease: Lease,
        plan: RollbackPlan,
        target: RollbackTarget,
        crashPoint: CrashPoint = CrashPoint.crashPoint,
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
            val completed = journal.completed(job, n + 1)
            if (completed.size == n + 1) return@holdingFor

            val done = doneBits(completed, n + 1)

            // A crash point is asking to be interrupted between two specific steps, which a batch
            // would swallow.
            if (crashPoint != CrashPoint.crashPoint) {
                runOneByOne(
                    job = job,
                    plan = plan,
                    target = target,
                    crashPoint = crashPoint,
                    done = done,
                )
                return@holdingFor
            }

            runBatches(job, plan, target, done, direct = completed.isEmpty())

            if (n == 0) releaseAlone(
                job = job,
                plan = plan,
                target = target,
                crashPoint = crashPoint,
                done = done,
            )
        }
    }

    private suspend fun runBatches(
        job: RollbackJobId,
        plan: RollbackPlan,
        target: RollbackTarget,
        done: BitSet,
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
                val pending = done.nextClearBit(from) < until
                val needRelease = until == n && !done[n]
                if (pending || needRelease) {
                    executor.atomically {
                        if (pending) applyBatch(job, plan, target, done, from, until, direct)
                        if (needRelease) {
                            if (!direct) executor.release(job, plan, target, nextTxnId())
                            journal.markCompleted(job, n)
                            done.set(n)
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
        done: BitSet,
        from: Int,
        until: Int,
        direct: Boolean,
    ) {
        executor.applyAll(
            job,
            pendingSlice(plan.steps, done, from, until),
            nextTxnId(),
            nextTxn = nextTxnId,
            plan = if (direct) plan else null,
            target = if (direct) target else null,
        )
        journal.markCompleted(job, from, until)
        done.set(from, until)
    }

    private suspend fun runOneByOne(
        job: RollbackJobId,
        plan: RollbackPlan,
        target: RollbackTarget,
        crashPoint: CrashPoint,
        done: BitSet,
    ) {
        for (index in plan.steps.indices) {
            if (done[index]) continue
            executor.atomically {
                crashPoint.checkBefore(index)
                executor.apply(job, plan.steps[index], nextTxnId())
                journal.markCompleted(job, index)
                done.set(index)
            }
        }
        releaseAlone(
            job = job,
            plan = plan,
            target = target,
            crashPoint = crashPoint,
            done = done,
        )
    }

    private suspend fun releaseAlone(
        job: RollbackJobId,
        plan: RollbackPlan,
        target: RollbackTarget,
        crashPoint: CrashPoint,
        done: BitSet,
    ) {
        val index = plan.steps.size
        if (done[index]) return
        executor.atomically {
            crashPoint.checkBefore(index)
            executor.release(job, plan, target, nextTxnId())
            journal.markCompleted(job, index)
        }
    }

    companion {
        private const val DEFAULT_BATCH_SIZE = 4096

        private fun pendingSlice(steps: List<RollbackStep>, done: BitSet, from: Int, until: Int): List<RollbackStep> {
            val pending = (from until until).filterNot(done::get)
            return if (pending.size == until - from) steps.subList(from, until) else pending.map(steps::get)
        }
    }
}
