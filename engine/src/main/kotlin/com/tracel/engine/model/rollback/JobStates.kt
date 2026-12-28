package com.tracel.engine.model.rollback

import com.tracel.engine.model.lot.LotId

/**
 * The lots a job has to itself while it runs.
 */
public data class Lease(
    public val job: RollbackJobId,
    public val lotIds: Set<LotId>,
)

/**
 * What asking for a lease answered.
 */
public sealed interface LeaseAcquisition {
    /**
     * Granted lease.
     */
    public data class Granted(public val lease: Lease) : LeaseAcquisition

    /**
     * Denied lease.
     */
    public data class Denied(public val conflicts: Map<LotId, RollbackJobId>) : LeaseAcquisition
}

/**
 * The answer to asking for a rollback's lots, given before anything in the world has been touched,
 * so that a refusal costs nothing.
 */
public sealed interface Reservation {
    /**
     * Every lot the [plan] touches is leased to [job] under [lease], and stays so until
     * `RollbackLedger.apply` runs or `RollbackLedger.cancel` gives them back.
     */
    public data class Granted(
        public val job: RollbackJobId,
        public val lease: Lease,
        public val plan: RollbackPlan,
        public val witness: Long,
    ) : Reservation

    /**
     * Some of the lots are leased to other jobs; [conflicts] says which, and to whom. Nothing is held.
     */
    public data class Blocked(public val conflicts: Map<LotId, RollbackJobId>) : Reservation

    /**
     * The ledger moved between planning and leasing, in a way that changes what this job would do;
     * the plan no longer holds. Nothing is held.
     *
     * [replan] is the plan that does, as of ledger version [replannedAt]. Handed back in as a prepared plan,
     * the next reserve only checks it again instead of planning a third time.
     */
    public data class Stale(public val replan: RollbackPlan, public val replannedAt: Long? = null) : Reservation
}

/**
 * How `RollbackLedger.run` ended.
 */
public sealed interface RollbackOutcome {
    /**
     * The plan was applied and its lots are leased no more.
     */
    public data class Applied(public val plan: RollbackPlan) : RollbackOutcome

    /**
     * Some lots are leased to other jobs; [conflicts] says which, and to whom. Nothing was done.
     */
    public data class Blocked(public val conflicts: Map<LotId, RollbackJobId>) : RollbackOutcome

    /**
     * The ledger moved between planning and leasing; [replan] is the plan that holds now. Nothing was done.
     */
    public data class Stale(public val replan: RollbackPlan) : RollbackOutcome

    /**
     * An item moved after the lots were leased, before the plan was written. Nothing was done.
     */
    public data object Outrun : RollbackOutcome
}

/**
 * How `UndoLedger.undo` ended.
 */
public sealed interface UndoOutcome {
    /**
     * No job by that id is on an undo stack.
     */
    public data object NotFound : UndoOutcome

    /**
     * Some lots are leased to other jobs; [conflicts] says which, and to whom. Nothing was undone.
     */
    public data class Blocked(public val conflicts: Map<LotId, RollbackJobId>) : UndoOutcome

    /**
     * Ledger undo finished.
     *
     * Physical restore has not run for this job.
     */
    public data class Undone(public val steps: List<UndoStep>) : UndoOutcome

    /**
     * The journal says it was undone already, so nothing was done.
     */
    public data object AlreadyUndone : UndoOutcome
}
