package com.tracel.engine.model.lot

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.Quantity

/**
 * A lot on its way from one holder to another, all [quantity] of it.
 */
public data class LotMove(
    public val lotId: LotId,
    public val from: HolderId,
    public val to: HolderId,
    public val quantity: Quantity,
)
