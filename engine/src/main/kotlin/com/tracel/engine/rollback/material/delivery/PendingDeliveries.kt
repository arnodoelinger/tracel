package com.tracel.engine.rollback.material.delivery

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.PendingDelivery
import com.tracel.engine.model.rollback.RollbackJobId
import java.util.UUID

/**
 * A durable queue of [PendingDelivery]s, keyed by the player who is owed.
 */
public interface PendingDeliveries {
    /**
     * Queues every entry in [deltas] for [player] as one durable batch.
     */
    public suspend fun enqueueAll(
        player: UUID,
        deltas: Map<ItemKey, Long>,
        job: RollbackJobId,
        nowMillis: Long,
        stash: Boolean = false,
    )

    /**
     * Atomically reads and deletes every entry owed to [player].
     */
    public suspend fun claimFor(player: UUID): List<PendingDelivery>
}
