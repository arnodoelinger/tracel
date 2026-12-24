package com.tracel.engine.model.flow

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity

/**
 * One line of a transaction.
 */
public data class Flow(
    public val itemKey: ItemKey,
    public val quantity: Quantity,
    public val source: HolderId,
    public val destination: HolderId,
    public val kind: FlowKind,
)
