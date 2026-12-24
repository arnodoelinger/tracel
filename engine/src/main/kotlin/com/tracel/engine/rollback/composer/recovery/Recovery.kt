package com.tracel.engine.rollback.composer.recovery

import com.tracel.engine.model.rollback.Recovered
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.rollback.job.RollbackProgress
import com.tracel.engine.rollback.job.RollbackSlot
import com.tracel.engine.rollback.job.RollbackStatus

/**
 * Jobs a crash cut short, brought to one end or the other.
 */
public class Recovery internal constructor(
    private val approver: RecoveryApprover,
    private val applier: RecoveryApplier,
    private val progress: RollbackProgress,
    private val slot: RollbackSlot,
) {
    @Volatile
    private var unsaved: Map<RollbackJobId, RollbackStatus> = emptyMap()

    /**
     * Finishes, or takes back, whatever a crash cut short. Once, before anyone asks for more.
     */
    public suspend fun run(): List<Recovered> = slot.running {
        val [undone, others] = progress.cutShort().entries.partition { it.value.isUndo }
        (undone.sortedByDescending { it.key.raw } + others.sortedBy { it.key.raw }).map { approver.approve(it, applier) }
    }

    /**
     * The server has gone round saving its world once more. What was over before the last time
     * is on disk by now; with [last] nothing comes after this, and all of it counts as saved.
     */
    public suspend fun worldSaved(last: Boolean = false) {
        val over = progress.cutShort().filterValues { it.isOver }
        val saved = if (last) over else over.filter { [job, status] -> unsaved[job] == status }
        for ([job, status] in saved) progress.saved(job, status)
        unsaved = over - saved.keys
    }
}
