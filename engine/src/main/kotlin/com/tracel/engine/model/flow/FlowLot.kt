package com.tracel.engine.model.flow

import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId

/**
 * Which lot one flow of a transaction actually moved, and how much of it.
 */
public data class FlowLot(
    public val flowIndex: Int,
    public val lotId: LotId,
    public val quantity: Quantity,
)
