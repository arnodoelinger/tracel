package com.tracel.engine.rollback.involution.plan

import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity
import com.tracel.model.lot.LotId

/**
 * An ingredient of a craft that is made again: [quantity] of [itemKey] that came from lot [lotId].
 */
public data class RemakeInput(
    public val lotId: LotId,

    public val itemKey: ItemKey,

    public val quantity: Quantity,
)
