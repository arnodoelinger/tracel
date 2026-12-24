package com.tracel.engine.model.lot

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.transaction.TxnId

/**
 * An immutable batch of units, created once by [createdBy] and never edited
 * again. A lot's identity survives it moving between holders or being spent.
 *
 * @see LotEdge
 */
public data class Lot(
    public val id: LotId,
    public val itemKey: ItemKey,
    public val quantity: Quantity,
    public val createdBy: TxnId,
)
