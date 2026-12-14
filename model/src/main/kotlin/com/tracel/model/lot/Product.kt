package com.tracel.model.lot

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity

/**
 * What a craft produces. Exactly one product per craft.
 */
public data class Product(public val holder: HolderId, public val itemKey: ItemKey, public val quantity: Quantity)
