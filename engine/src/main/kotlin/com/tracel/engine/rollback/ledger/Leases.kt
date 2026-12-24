package com.tracel.engine.rollback.ledger

import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.Lease
import com.tracel.engine.model.rollback.LeaseAcquisition
import com.tracel.engine.model.rollback.RollbackJobId

/**
 * Who is allowed to touch which lots.
 */
public abstract class Leases {
    /**
     * Reserves every lot in [lotIds] for [job], or nothing at all.
     */
    public abstract suspend fun tryReserve(job: RollbackJobId, lotIds: Set<LotId>): Map<LotId, RollbackJobId>

    /**
     * Gives back everything [job] holds.
     */
    public abstract suspend fun release(job: RollbackJobId)

    /**
     * Frees every lease older than [maxAgeMillis] as of [nowMillis].
     *
     * The backstop for a job that died with the process still holding its lots.
     *
     * @return the jobs that were reaped.
     */
    public abstract suspend fun reapAbandoned(nowMillis: Long, maxAgeMillis: Long): Set<RollbackJobId>

    /**
     * Asks for [lotIds] on behalf of [job]. Granted or denied whole.
     */
    public suspend fun acquire(job: RollbackJobId, lotIds: Set<LotId>): LeaseAcquisition {
        val conflicts = tryReserve(job, lotIds)
        return if (conflicts.isEmpty()) {
            LeaseAcquisition.Granted(Lease(job, lotIds))
        } else {
            LeaseAcquisition.Denied(conflicts)
        }
    }

    /**
     * Runs [block] and gives [job]'s lots back when it is over.
     */
    public suspend fun <R> holdingFor(job: RollbackJobId, block: suspend () -> R): R = try {
        block()
    } finally {
        release(job)
    }
}
