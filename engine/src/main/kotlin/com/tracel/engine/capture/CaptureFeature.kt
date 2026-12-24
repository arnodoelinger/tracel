package com.tracel.engine.capture

import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.Product

/**
 * Everything that can happen to items.
 *
 * Never waits: call it from the event.
 */
public interface CaptureFeature {
    /**
     * [count] of [item] went from one holder to another.
     */
    public fun move(deed: Deed, item: ItemKey, count: Long, from: HolderId, to: HolderId)

    /**
     * Everything [from] had went to [to].
     */
    public fun empty(deed: Deed, from: HolderId, to: HolderId)

    /**
     * Holders gained and lost, and who gave to whom is worked out later.
     */
    public fun change(deed: Deed, deltas: List<HolderDelta>)

    /**
     * [ingredients] became [product], which went straight [into] another holder if there is one.
     */
    public fun craft(deed: Deed, ingredients: List<Ingredient>, product: Product, into: HolderId? = null)
}
