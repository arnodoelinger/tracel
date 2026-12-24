package com.tracel.engine.rollback.job

import com.tracel.engine.model.log.SeqSet
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.rollback.ledger.LedgerJournal

private const val LEDGER_BACK = 0
private const val ITEMS_BACK = Int.MAX_VALUE

/**
 * How far every job has got, kept on disk, so that a crash at any point can be put right.
 */
internal class RollbackProgress(
    private val jobs: RollbackJobs,
    private val rolledRecords: RolledRecords,
    private val journal: LedgerJournal,
) {
    /**
     * What [job] did, or was going to do. `null` once it is forgotten.
     */
    suspend fun find(job: RollbackJobId): RollbackJobRecord? = jobs.find(job)

    /**
     * Whether [job] is still there to be undone.
     */
    suspend fun isUndoable(job: RollbackJobId): Boolean = jobs.isUndoable(job)

    /**
     * Writes down what [record] is about to do, and that it takes back the log records in [taken].
     *
     * Once this returns, a crash can no longer lose the job, and the ledger may move.
     */
    suspend fun begin(record: RollbackJobRecord, taken: SeqSet) {
        jobs.begin(record)
        rolledRecords.mark(record.id.raw, taken, System.currentTimeMillis())
        jobs.ready(record.id)
    }

    /**
     * [record] is in the world, with only the steps in [create] and [destroy] really done.
     * From here on it can be undone.
     */
    suspend fun finish(record: RollbackJobRecord, create: List<StructureStep>, destroy: List<StructureStep>) {
        jobs.finish(record, create, destroy)
    }

    /**
     * [job] is about to be undone: [undone] ends that, or [stays].
     */
    suspend fun undoing(job: RollbackJobId) {
        jobs.undoing(job)
    }

    /**
     * Whether an undo of [job] has moved the ledger.
     */
    suspend fun ledgerBack(job: RollbackJobId): Boolean = journal.isCompleted(job, LEDGER_BACK)

    /**
     * An undo of [job] has handed the items out, and must not do it again.
     */
    suspend fun noteItemsBack(job: RollbackJobId) {
        journal.markCompleted(job, ITEMS_BACK)
    }

    /**
     * Whether an undo of [job] has handed the items out as well.
     */
    suspend fun itemsBack(job: RollbackJobId): Boolean = journal.isCompleted(job, ITEMS_BACK)

    /**
     * Nothing came of undoing [job]: it can be undone later.
     */
    suspend fun stays(job: RollbackJobId) {
        jobs.stays(job)
    }

    /**
     * [job] is taken back: lookups show what it had undone again.
     */
    suspend fun undone(job: RollbackJobId) {
        jobs.undone(job)
        rolledRecords.restore(job.raw)
    }

    /**
     * Nothing of [job] is left in the world: nothing of it stays on disk.
     */
    suspend fun forget(job: RollbackJobId) {
        jobs.markUndone(job)
        rolledRecords.restore(job.raw)
    }

    /**
     * Jobs the world on disk may have only a part of, or nothing at all, and how far each has got.
     */
    suspend fun cutShort(): Map<RollbackJobId, RollbackStatus> = jobs.cutShort()

    /**
     * The world on disk has all of [job] as it was at [status].
     */
    suspend fun saved(job: RollbackJobId, status: RollbackStatus) {
        jobs.settled(job, status)
    }
}
