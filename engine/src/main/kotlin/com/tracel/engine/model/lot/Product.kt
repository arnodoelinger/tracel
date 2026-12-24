package com.tracel.engine.model.lot

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity

/**
 * What a craft produces. Exactly one product per craft.
 */
public data class Product(public val holder: HolderId, public val itemKey: ItemKey, public val quantity: Quantity)
