package com.tracel.engine.ledger.repository

import com.tracel.engine.common.io.attempt
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.transaction.TxnId

/**
 * The lots themselves: creating one and reading it back.
 */
public interface Lots {
    /**
     * Creates a new lot of [itemKey] with [quantity], and records that it was created by [createdBy].
     */
    public suspend fun createLot(itemKey: ItemKey, quantity: Quantity, createdBy: TxnId): Lot

    /**
     * Fetches the lot with [id], or throws if it does not exist.
     */
    public suspend fun lot(id: LotId): Lot

    /**
     * Warms whatever [lot] reads from for every one of [ids], in one pass.
     */
    public suspend fun prefetchLots(ids: Collection<LotId>) {
        for (id in ids) attempt { lot(id) }
    }

    /**
     * [lot] for many ids in one snapshot.
     */
    public suspend fun lotsOfAll(ids: Collection<LotId>): Map<LotId, Lot> = ids.associateWith { lot(it) }
}
