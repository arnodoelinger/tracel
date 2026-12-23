package com.tracel.engine.rollback.material

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.EntityCensus
import com.tracel.model.rollback.InvolutionStep
import com.tracel.model.rollback.PreflightResult
import com.tracel.model.rollback.RestorationReport
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackPlan
import com.tracel.model.rollback.RollbackTarget
import kotlinx.coroutines.CompletableDeferred
import java.util.*

/**
 * Transaction-log half as composition sees it: make the world agree with what
 * the ledger already did.
 */
public interface MaterialHalf {
    /**
     * Per-holder deltas, once, before the ledger runs. After unmake the output lot is gone.
     */
    public suspend fun deltasFor(plan: RollbackPlan, target: RollbackTarget): Map<HolderId, Map<ItemKey, Long>>

    /**
     * The same for undo, which needs no ledger read at all.
     */
    public fun deltasForUndo(steps: List<InvolutionStep>, noise: Set<LotId>): Map<HolderId, Map<ItemKey, Long>>

    /**
     * Refuses, before anything moves, what no part of the job could survive:
     * a world that is not there, an addon that is gone.
     *
     * Everything else is per-holder.
     */
    public fun preflight(deltas: Map<HolderId, Map<ItemKey, Long>>): PreflightResult

    /**
     * One global census of uuid destinations. Skips hulls structure is [respawning] right now.
     */
    public suspend fun locate(deltas: Map<HolderId, Map<ItemKey, Long>>, respawning: Set<UUID> = emptySet()): EntityCensus

    /**
     * After ledger apply. The ledger already committed.
     */
    public suspend fun restore(
        deltas: Map<HolderId, Map<ItemKey, Long>>,
        job: RollbackJobId,
        knownGone: Set<HolderId>? = null,
        census: EntityCensus = EntityCensus.empty,
        settled: CompletableDeferred<Set<HolderId>>? = null,
        asOf: Long? = null,
    ): RestorationReport

    /**
     * What of [deltas] the world still lacks, for a job whose books moved and whose
     * items may or may not have.
     */
    public suspend fun owed(deltas: Map<HolderId, Map<ItemKey, Long>>): Owed

    /**
     * After the ledger undid. [asOf] is the original job's run time, not the historical target.
     */
    public suspend fun undoRestore(
        steps: List<InvolutionStep>,
        job: RollbackJobId,
        noise: Set<LotId>,
        asOf: Long? = null
    ): RestorationReport

    /**
     * Worn tools the plan reached, back to the damage they had at [asOf]. After [restore].
     */
    public suspend fun rewear(plan: RollbackPlan, target: RollbackTarget, job: RollbackJobId, asOf: Long)

    /**
     * The same after an undo: back to the damage they had when the job ran, [asOf]. After [undoRestore].
     */
    public suspend fun rewearUndo(steps: List<InvolutionStep>, asOf: Long)

    /**
     * Spawn returns onto vanished drops, after the origin container is gone.
     */
    public suspend fun respawnReturnedDrops(
        steps: List<InvolutionStep>,
        job: RollbackJobId,
        hullAt: Map<UUID, HolderId> = emptyMap(),
        shortfall: Map<ItemKey, Long> = emptyMap(),
    ): RestorationReport
}

/**
 * What is certain to be missing, [deltas], and who cannot be told about: [unsure].
 */
public class Owed(public val deltas: Map<HolderId, Map<ItemKey, Long>>, public val unsure: Set<HolderId>)

/**
 * All planning needs from the live world: which uuid holders are already gone.
 */
public interface WorldCensus {
    /**
     * One global pass. The planner uses it so vanished lots are compensated, not taken.
     */
    public suspend fun vanishedEntities(holders: Set<HolderId>): Set<HolderId>
}
