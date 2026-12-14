package com.tracel.engine.ledger

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity
import com.tracel.model.lot.Lot
import com.tracel.model.lot.LotPortion

/**
 * One ingredient a craft consumes.
 */
public data class Ingredient(public val holder: HolderId, public val itemKey: ItemKey, public val quantity: Quantity)

/**
 * What a craft produces. Exactly one product per craft.
 */
public data class Product(public val holder: HolderId, public val itemKey: ItemKey, public val quantity: Quantity)

/**
 * What a craft did: the lot it produced, and what it ate to produce it.
 *
 * [consumed] holds one list per ingredient, in the order the ingredients were given.
 */
public data class CraftResult(public val output: Lot, public val consumed: List<List<LotPortion>>)
