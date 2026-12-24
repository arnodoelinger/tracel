package com.tracel.engine.ledger

import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.lot.Product

/**
 * One ingredient a craft consumes.
 */
public data class Ingredient(public val holder: HolderId, public val itemKey: ItemKey, public val quantity: Quantity)

/**
 * What a craft did: the lot it produced, and what it ate to produce it.
 *
 * [consumed] holds one list per ingredient, in the order the ingredients were given.
 */
public data class CraftResult(public val output: Lot, public val consumed: List<List<LotPortion>>)

/**
 * What a craft logs: ingredients used up, product made.
 */
internal fun craftFlows(ingredients: List<Ingredient>, product: Product): List<Flow> =
    ingredients.map { it.used(FlowKind.TRANSFORM_IN) } + Flow(
        itemKey = product.itemKey,
        quantity = product.quantity,
        source = HolderId.Source(SourceKind.CRAFT),
        destination = product.holder,
        kind = FlowKind.TRANSFORM_OUT,
    )

/**
 * An ingredient used up.
 */
internal fun Ingredient.used(kind: FlowKind): Flow = Flow(
    itemKey = itemKey,
    quantity = quantity,
    source = holder,
    destination = HolderId.Sink(SinkKind.CRAFT_CONSUME),
    kind = kind,
)
