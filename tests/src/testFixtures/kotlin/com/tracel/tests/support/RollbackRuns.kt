package com.tracel.tests.support

import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.Reservation
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.RollbackOutcome
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.ledger.apply.RollbackLedger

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
