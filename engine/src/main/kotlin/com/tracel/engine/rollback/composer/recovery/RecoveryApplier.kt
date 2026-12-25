package com.tracel.engine.rollback.composer.recovery

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.Recovered
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.rollback.approval.Applier
import com.tracel.engine.rollback.composer.writing.WorldWriting
import com.tracel.engine.rollback.job.RollbackProgress
import com.tracel.engine.rollback.job.RollbackStatus
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.material.wear.rewear
import com.tracel.engine.rollback.structure.Structures
import com.tracel.engine.rollback.world.Rules

/**
 * Writes what a crash kept out of the world, and closes the job.
 *
 * Some of it may be there from before the crash. Blocks that stand are passed over, and only
 * items that are certain to be missing are moved.
 */
internal class RecoveryApplier(
    private val structure: Structures,
    private val material: Materials,
    private val progress: RollbackProgress,
    private val writing: WorldWriting,
    private val rules: Rules,
) : Applier<RecoveryOrder, Recovered> {
    override suspend fun apply(order: RecoveryOrder): Recovered {
        val unsure = writing.of(order.steps) { written ->
            // Some may have been there before the crash, and not woken: all of them count
            written += order.steps
            val _ = structure.restore(order.before.steps, order.before.how)
            val unsure = if (order.status == RollbackStatus.BEGUN) emptySet() else moveOwed(order)
            val _ = structure.restore(order.after.steps, order.after.how)
            unsure
        }
        return Recovered(order.job.id, close(order.job, order.status), order.job.by, unsure)
    }

    private suspend fun moveOwed(order: RecoveryOrder): Set<HolderId> {
        val job = order.job
        val undo = order.status.isUndo
        val owed = material.owed(order.deltas, job.id, undo)
        val _ = material.restore(
            deltas = owed.deltas,
            job = job.id,
            asOf = if (undo) job.executedAtMillis else job.targetTimeMillis,
            undo = undo,
        )
        if (!undo) material.rewear(job, order.deltas, rules)
        return owed.unsure
    }

    private suspend fun close(job: RollbackJobRecord, status: RollbackStatus): Recovered.End {
        when (status) {
            RollbackStatus.BEGUN -> progress.forget(job.id)
            RollbackStatus.READY, RollbackStatus.DONE -> progress.finish(job, job.create, job.destroy)
            RollbackStatus.UNDOING, RollbackStatus.UNDONE -> progress.undone(job.id)
        }
        return when (status) {
            RollbackStatus.BEGUN -> Recovered.End.TAKEN_BACK
            RollbackStatus.READY -> Recovered.End.FINISHED
            RollbackStatus.UNDOING -> Recovered.End.UNDONE
            RollbackStatus.DONE, RollbackStatus.UNDONE -> Recovered.End.RENEWED
        }
    }
}
