package com.tracel.tests.support

import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.ledger.apply.RollbackLedger
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.Reservation
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackJobRecord
import com.tracel.model.rollback.RollbackOutcome
import com.tracel.model.rollback.RollbackTarget

/**
 * Reserves and applies in one go, and records the job in [jobs], if given, for an undo.
 */
suspend fun RollbackLedger.run(
    job: RollbackJobId,
    rootLots: List<LotId>,
    target: RollbackTarget,
    jobs: RollbackJobs? = null,
): RollbackOutcome = when (val reservation = reserve(job, rootLots, target)) {
    is Reservation.Blocked -> RollbackOutcome.Blocked(reservation.conflicts)
    is Reservation.Stale -> RollbackOutcome.Stale(reservation.replan)
    is Reservation.Granted -> apply(reservation, target).also {
        jobs?.save(RollbackJobRecord(job, reservation.plan, target))
    }
}
