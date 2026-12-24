package com.tracel.engine.model.rollback

import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.world.BlockPos
import java.util.*

/**
 * Per-holder apply.
 */
public sealed interface ApplyResult {
    /**
     * Result has been applied.
     */
    public data object Ok : ApplyResult

    /**
     * Result failed.
     */
    public data class Failed(val reason: String, val short: Map<ItemKey, Long>? = null) : ApplyResult

    /**
     * Queued result.
     */
    public data class Queued(val note: String) : ApplyResult
}

public val ENTITY_GONE_AT_PLAN: ApplyResult.Failed =
    ApplyResult.Failed("the entity was already gone when this rollback was planned, so nothing was taken from it")

public val ENTITY_GONE_AFTER_RESTORE: ApplyResult.Failed =
    ApplyResult.Failed("the entity was still not there after the restore should have put it back")

/**
 * A tool that ended up in [holder] and should wear what its [history] says:
 * [lot] is the lot it is now, [fresh] when it is new and has no wear of its own yet.
 */
public data class WearEnd(val history: LotId, val lot: LotId, val holder: HolderId, val fresh: Boolean)

/**
 * Entity-named holders.
 */
public class EntityCensus(
    public val at: Map<UUID, HolderId.Block>,
    public val missing: Set<UUID>,
    public val trackerNeeded: Set<UUID>,
) {
    companion {
        public val empty: EntityCensus = EntityCensus(emptyMap(), emptySet(), emptySet())
    }
}

/**
 * One overflowed stack, on the ground, waiting for the ledger to be told where it went.
 */
public class Spill(public val holder: HolderId, public val delta: HolderDelta, public val at: BlockPos)

/**
 * One unit of material a restore owes (or owes back from) a player who was offline at the time.
 */
public data class PendingDelivery(
    public val id: Long,
    public val itemKey: ItemKey,
    public val delta: Long,
    public val job: RollbackJobId,
    public val stash: Boolean = false,
)
