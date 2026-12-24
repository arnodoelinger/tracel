package com.tracel.engine.model.lot

import com.tracel.engine.model.item.Quantity

/**
 * A quantity taken from one specific lot by a withdrawal — which batch, how much.
 */
public data class LotPortion(public val lotId: LotId, public val quantity: Quantity)
