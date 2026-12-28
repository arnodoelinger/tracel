package com.tracel.engine.rollback.ledger.undo

import com.tracel.engine.common.io.rescue
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.rollback.LeaseAcquisition
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.UndoOutcome
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.ledger.Leases
import com.tracel.engine.rollback.ledger.LedgerJournal

/**
 * Undoes an applied job in the ledger.
 *
 * Does not replan-and-compare; the recorded plan is the truth.
 */
public class UndoLedger(
    private val jobs: RollbackJobs,
    private val ledger: LotRepository,
    private val leases: Leases,
    private val journal: LedgerJournal,
    private val writer: UndoWriter,
) {
    public suspend fun undo(job: RollbackJobId): UndoOutcome {
        val record = jobs.find(job) ?: return UndoOutcome.NotFound
        val acquisition = leases.acquire(job, record.plan.touchedLots)
        if (acquisition is LeaseAcquisition.Denied) return UndoOutcome.Blocked(acquisition.conflicts)

        return leases.holdingFor(job) {
            // The caller must not give the items out a second time
            if (journal.isCompleted(job, FIRST_STEP)) return@holdingFor UndoOutcome.AlreadyUndone

            repeat(RETRIES) { attempt(record)?.let { return@holdingFor it } }
            write(record)
        }
    }

    private suspend fun attempt(record: RollbackJobRecord): UndoOutcome? {
        val witness = ledger.version()
        return rescue({ failure -> if (ledger.version() == witness) throw failure else null }) { write(record) }
    }

    private suspend fun write(record: RollbackJobRecord): UndoOutcome {
        val steps = UndoSteps(ledger).plan(record)
        writer.execute(record.id, steps)
        return UndoOutcome.Undone(steps)
    }

    companion {
        private const val FIRST_STEP = 0
        private const val RETRIES = 2
    }
}
