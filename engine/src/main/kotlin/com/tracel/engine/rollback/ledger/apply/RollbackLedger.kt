package com.tracel.engine.rollback.ledger.apply

import com.tracel.engine.common.io.rescue
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.*
import com.tracel.engine.rollback.ledger.Leases
import com.tracel.engine.rollback.ledger.plan.LotPlanner

/**
 * The safe way to run a rollback: plan -> [reserve] -> [apply].
 */
public class RollbackLedger(
    private val ledger: LotRepository,
    private val leases: Leases,
    private val writer: RollbackWriter,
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
        val planner = LotPlanner(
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
        val granted = Reservation.Granted(
            job = job,
            lease = lease,
            plan = plan,
            witness = witness,
        )

        // Only its own lots matter: on a live server something else always changed
        if (!ledger.changedSince(plan.touchedLots, witness)) return granted

        val replannedAt = ledger.version()
        val replan = try {
            planner.plan(rootLots)
        } catch (failure: Throwable) {
            cancel(granted)
            throw failure
        }
        if (replan == plan) return granted.copy(witness = replannedAt)

        cancel(granted)
        return Reservation.Stale(replan, replannedAt)
    }

    /**
     * Runs what [reserve] granted. A lease holds other rollbacks off, not the players:
     * an item that moved since then makes it [RollbackOutcome.Outrun].
     */
    public suspend fun apply(reservation: Reservation.Granted, target: RollbackTarget): RollbackOutcome =
        leases.holdingFor(reservation.job) {
            rescue({ failure ->
                if (!ledger.changedSince(reservation.plan.touchedLots, reservation.witness)) throw failure
                RollbackOutcome.Outrun
            }) {
                writer.execute(reservation.job, reservation.plan, target)
                RollbackOutcome.Applied(reservation.plan)
            }
        }

    /**
     * Gives back what [reserve] leased when [apply] never ran: a structure pass
     * failing first left the lots leased till restart.
     */
    public suspend fun cancel(reservation: Reservation.Granted) {
        leases.release(reservation.job)
    }

    /**
     * Whether [apply] moved the ledger for [job]. It does all of [plan] at once,
     * or none of it.
     */
    public suspend fun applied(job: RollbackJobId, plan: RollbackPlan): Boolean = writer.finished(job, plan)
}
