package com.tracel.engine.rollback.job

import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.rollback.apply.RollbackExecutor
import com.tracel.engine.rollback.lease.Leases
import com.tracel.engine.rollback.plan.RollbackPlanner
import com.tracel.model.holder.HolderId
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.LeaseAcquisition
import com.tracel.model.rollback.PreparedPlan
import com.tracel.model.rollback.Reservation
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackOutcome
import com.tracel.model.rollback.RollbackPlan
import com.tracel.model.rollback.RollbackTarget

/**
 * The safe way to run a rollback: plan -> [reserve] -> [apply].
 */
public class RollbackJobCoordinator(
    private val ledger: LotRepository,
    private val leases: Leases,
    private val executor: RollbackExecutor,
) {
    /**
     * Plans, reserves and verifies — everything that can still say no.
     */
    public suspend fun reserve(
        job: RollbackJobId,
        rootLots: List<LotId>,
        target: RollbackTarget,
        vanished: Set<HolderId> = emptySet(),
        prepared: PreparedPlan? = null,
        structural: Boolean = true,
        covered: Set<HolderId>? = null,
    ): Reservation {
        val planner = RollbackPlanner(
            repo = ledger,
            vanished = vanished,
            structural = structural,
            covered = covered,
            target = target,
        )
        val witness = prepared?.witness ?: ledger.version()
        val plan = prepared?.plan ?: planner.plan(rootLots)

        val lease = when (val acquisition = leases.acquire(job, plan.touchedLots)) {
            is LeaseAcquisition.Denied -> return Reservation.Blocked(acquisition.conflicts)
            is LeaseAcquisition.Granted -> acquisition.lease
        }
        val granted = Reservation.Granted(job, lease, plan)

        // Only its own lots matter: on a live server something else always changed
        if (!ledger.changedSince(plan.touchedLots, witness)) return granted

        val replannedAt = ledger.version()
        val replan = try {
            planner.plan(rootLots)
        } catch (failure: Throwable) {
            cancel(granted)
            throw failure
        }
        if (replan == plan) return granted

        cancel(granted)
        return Reservation.Stale(replan, replannedAt)
    }

    /**
     * Runs what [reserve] granted. Nothing here can refuse; the refusing was
     * done up there.
     */
    public suspend fun apply(reservation: Reservation.Granted, target: RollbackTarget): RollbackOutcome =
        leases.holdingFor(reservation.job) {
            executor.execute(reservation.job, reservation.plan, target)
            RollbackOutcome.Applied(reservation.plan)
        }

    /**
     * Gives back what [reserve] leased when [apply] never ran: a structure pass
     * failing first left the lots leased till restart.
     */
    public suspend fun cancel(reservation: Reservation.Granted) {
        leases.release(reservation.job)
    }

    /**
     * Whether [apply] moved the books for [job]. It does all of [plan] at once,
     * or none of it.
     */
    public suspend fun applied(job: RollbackJobId, plan: RollbackPlan): Boolean = executor.finished(job, plan)
}
