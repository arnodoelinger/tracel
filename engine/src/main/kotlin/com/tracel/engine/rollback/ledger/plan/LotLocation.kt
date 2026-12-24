package com.tracel.engine.rollback.ledger.plan

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId

/**
 * Where the material of a lot is now.
 */
internal sealed interface LotLocation {
    /**
     * At [holder], as itself or inside of what was crafted from it.
     */
    data class Held(val holder: HolderId, val quantity: Quantity) : LotLocation

    /**
     * In [children], each of which has a place of its own.
     */
    data class Split(val children: List<LotId>) : LotLocation

    /**
     * Another rollback paid for it already.
     */
    data object Settled : LotLocation

    /**
     * Nowhere it could be taken from: the craft it went into was unmade and left nothing behind, or it
     * stands in the world as a block. Nothing may be given back for it.
     */
    data object Gone : LotLocation
}
