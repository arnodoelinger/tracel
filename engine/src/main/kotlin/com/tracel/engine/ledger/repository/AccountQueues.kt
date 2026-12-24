package com.tracel.engine.ledger.repository

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.AccountLot
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.transaction.TxnId

/**
 * What each holder holds of each item, oldest lot first, and the consuming of it.
 */
public interface AccountQueues {
    /**
     * [holder]'s queue for [itemKey], oldest first.
     */
    public suspend fun accountQueue(holder: HolderId, itemKey: ItemKey): List<AccountLot>

    /**
     * Takes [quantity] out of the queue, oldest lots first, splitting the last one if it
     * holds more than is needed.
     *
     * Throws if there is not enough, and then nothing is taken.
     *
     * @return the portions taken. They are nowhere until somebody places them.
     */
    public suspend fun takeFifo(
        holder: HolderId,
        itemKey: ItemKey,
        quantity: Quantity,
        txn: TxnId,
    ): List<LotPortion>

    /**
     * What [holder] holds of [itemKey] in total, without reading the queue that says so.
     */
    public suspend fun totalOf(holder: HolderId, itemKey: ItemKey): Long

    /**
     * Everything [holder] holds, per item key. Items it holds none of are left out.
     */
    public suspend fun totalsAt(holder: HolderId): Map<ItemKey, Quantity>
}
