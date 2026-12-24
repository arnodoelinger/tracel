package com.tracel.engine.rollback.material.delivery

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.PendingDelivery

/**
 * What was queued for one player while they were away, claimed: [claimed] as it stood,
 * [owed] netted per item and inventory, [wear] the damage their tools had.
 */
public class ClaimedDeliveries(
    public val claimed: List<PendingDelivery>,
    public val wear: Map<ItemKey, List<ByteArray>>,
) {
    public val owed: List<PendingDelivery> = claimed.groupBy { (val itemKey, val stash) -> itemKey to stash }
        .map { [_, entries] -> entries.first().copy(delta = entries.sumOf { it.delta }) }
        .filter { it.delta != 0L }
}
