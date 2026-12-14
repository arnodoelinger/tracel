package com.tracel.engine.rollback.material

import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.RollbackJobId
import java.util.*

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

/**
 * A durable queue of [PendingDelivery]s, keyed by the player who is owed.
 */
public interface PendingDeliveryRepository {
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

/**
 * The real stacks behind a [PendingDelivery], kept for the player who is owed them.
 */
public interface PendingWear {
    /**
     * Keeps every stack in [stacks] for [player], as one durable batch.
     */
    public suspend fun keepAll(player: UUID, stacks: Map<ItemKey, List<ByteArray>>)

    /**
     * Atomically reads and deletes every stack kept for [player],
     * in the order they were kept.
     */
    public suspend fun claimFor(player: UUID): Map<ItemKey, List<ByteArray>>
}
