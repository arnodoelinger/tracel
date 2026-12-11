package com.tracel.engine.rollback.material

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.rollback.material.census.EntityCensus
import com.tracel.engine.rollback.material.spill.Spill
import com.tracel.engine.rollback.material.spill.SpillSink
import com.tracel.engine.rollback.result.outcome.PreflightCheck
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.RollbackJobId
import com.tracel.platform.storage.UnitOfWork
import java.util.UUID

/**
 * What putting material back needs from the game: the rest of it is [MaterialRestoration].
 */
public interface MaterialWorld {
    public val ledger: LotLedger
    public val unit: UnitOfWork

    /**
     * Reasons to refuse before anything moves.
     */
    public val preflights: List<PreflightCheck<Map<HolderId, Map<ItemKey, Long>>>>

    /**
     * Those of [holders], entities, that are no longer in the world.
     */
    public suspend fun vanished(holders: Set<HolderId>): Set<HolderId>

    /**
     * Where the entities [deltas] name are now, once, for the whole job.
     *
     * Skips the [respawning] ones.
     */
    public suspend fun locate(deltas: Map<HolderId, Map<ItemKey, Long>>, respawning: Set<UUID>): EntityCensus

    /**
     * The item forms [deltas] mention, as bytes.
     */
    public suspend fun forms(deltas: Map<HolderId, Map<ItemKey, Long>>): Map<ItemKey, ByteArray>

    /**
     * Keeps [spills]: what did not fit where it was meant to go.
     */
    public suspend fun record(spills: Collection<Spill>)

    /**
     * The hands for one restore. Whatever must be shared between its calls lives in them;
     * [sink] gets the spills.
     */
    public fun begin(
        job: RollbackJobId,
        asOf: Long?,
        forms: Map<ItemKey, ByteArray>,
        gone: Set<HolderId>,
        census: EntityCensus,
        respawnAt: Map<HolderId.ItemEntity, HolderId>,
        sink: SpillSink,
    ): HolderRun

    /**
     * Puts [drops] on the ground again, each where [respawnAt] says.
     */
    public suspend fun respawn(
        drops: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
        respawnAt: Map<HolderId.ItemEntity, HolderId>,
        forms: Map<ItemKey, ByteArray>,
        sink: SpillSink,
    ): List<Pair<HolderId, ApplyResult>>

    /**
     * Puts the damage [ends] had at [asOf] back on the tools in them,
     * and on those [leaving] for good.
     */
    public suspend fun rewear(ends: List<WearEnd>, leaving: List<LotId>, asOf: Long)
}
