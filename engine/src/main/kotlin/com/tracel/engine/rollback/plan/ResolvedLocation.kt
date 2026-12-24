package com.tracel.engine.rollback.plan

import com.tracel.model.holder.HolderId
import com.tracel.model.item.Quantity
import com.tracel.model.lot.LotId

/**
 * Where the material of a lot is now.
 */
internal sealed interface ResolvedLocation {
    /**
     * At [holder], as itself or inside of what was crafted from it.
     */
    data class Held(val holder: HolderId, val quantity: Quantity) : ResolvedLocation

    /**
     * In [children], each of which has a place of its own.
     */
    data class Split(val children: List<LotId>) : ResolvedLocation

    /**
     * Another rollback paid for it already.
     */
    data object Settled : ResolvedLocation

    /**
     * Nowhere it could be taken from: the craft it went into was unmade and left nothing behind, or it
     * stands in the world as a block. Nothing may be given back for it.
     */
    data object Gone : ResolvedLocation
}
