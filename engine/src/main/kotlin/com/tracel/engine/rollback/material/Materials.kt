package com.tracel.engine.rollback.material

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.EntityCensus
import com.tracel.engine.model.rollback.PreflightResult
import com.tracel.engine.model.rollback.RestorationReport
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.rollback.UndoStep
import com.tracel.engine.rollback.material.deltas.Deltas
import kotlinx.coroutines.CompletableDeferred
import java.util.*
import java.util.UUID

/**
 * Transaction-log half as composition sees it: make the world agree with what
 * the ledger already did.
 */
public interface Materials {
    /**
     * Per-holder deltas, once, before the ledger runs. After unmake the output lot is gone.
     */
    public suspend fun deltasFor(plan: RollbackPlan, target: RollbackTarget): Deltas

    /**
     * The same for undo, which needs no ledger read at all.
     */
    public fun deltasForUndo(steps: List<UndoStep>, noise: Set<LotId>): Deltas

    /**
     * Refuses, before anything moves, what no part of the job could survive:
     * a world that is not there, an addon that is gone.
     *
     * Everything else is per-holder.
     */
    public fun preflight(deltas: Deltas): PreflightResult

    /**
     * One global census of uuid destinations. Skips hulls structure is [respawning] right now.
     */
    public suspend fun locate(deltas: Deltas, respawning: Set<UUID> = emptySet()): EntityCensus

    /**
     * After ledger apply. The ledger already committed.
     */
    public suspend fun restore(
        deltas: Deltas,
        job: RollbackJobId,
        knownGone: Set<HolderId>? = null,
        census: EntityCensus = EntityCensus.empty,
        settled: CompletableDeferred<Set<HolderId>>? = null,
        asOf: Long? = null,
    ): RestorationReport

    /**
     * What of [deltas] the world still lacks, for a job whose ledger moved and whose
     * items may or may not have.
     */
    public suspend fun owed(deltas: Deltas): Owed

    /**
     * After the ledger undid. [asOf] is the original job's run time, not the historical target.
     */
    public suspend fun undoRestore(
        steps: List<UndoStep>,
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
    public suspend fun rewearUndo(steps: List<UndoStep>, asOf: Long)

    /**
     * Spawn returns onto vanished drops, after the origin container is gone.
     */
    public suspend fun respawnReturnedDrops(
        steps: List<UndoStep>,
        job: RollbackJobId,
        hullAt: Map<UUID, HolderId> = emptyMap(),
        shortfall: Map<ItemKey, Long> = emptyMap(),
    ): RestorationReport
}
