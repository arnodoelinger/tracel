package com.tracel.engine.rollback.journal

import com.tracel.engine.rollback.lease.KeepsLease
import com.tracel.model.rollback.RollbackJobId

/**
 * Durable record of which steps of a rollback job have finished.
 *
 * After a crash, what [isCompleted] and [completed] say is what lets a resumed job skip everything that already
 * happened, instead of running it again and duplicating the result. Step [count] is the job's release step: the one
 * after the last.
 */
public interface Journal {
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

    /**
     * The finished steps of [job] among the first [count], counted from step 0.
     */
    public suspend fun completed(job: RollbackJobId, count: Int): Set<Int>
}

/**
 * A testing hook: makes journal exectutor throw [SimulatedCrash] right before
 * a chosen step. A test uses this to crash an execution at every possible
 * step index in turn, then hands the same journal to a fresh executor and
 * asserts it resumes correctly.
 */
public class CrashPoint private constructor(private val crashBeforeStep: Int?) {
    /**
     * @throws [SimulatedCrash] if [stepIndex] is the step this point was set to crash before.
     */
    public fun checkBefore(stepIndex: Int) {
        if (stepIndex == crashBeforeStep) throw SimulatedCrash(stepIndex)
    }

    companion {
        public val crashPoint: CrashPoint = CrashPoint(null)

        public fun before(stepIndex: Int): CrashPoint = CrashPoint(stepIndex)
    }
}

/**
 * Thrown by [CrashPoint] to simulate the process dying mid-step.
 */
public class SimulatedCrash(stepIndex: Int) : Exception("simulated crash before step $stepIndex"), KeepsLease
