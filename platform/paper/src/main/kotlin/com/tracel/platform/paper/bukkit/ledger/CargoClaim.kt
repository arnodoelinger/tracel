package com.tracel.platform.paper.bukkit.ledger

import org.bukkit.block.data.BlockData

/**
 * A [BlockData] flag that claims an item is inside, with the item itself gone.
 */
internal fun interface CargoClaim {
    /**
     * Clears the claim from the given [data].
     */
    fun clear(data: BlockData): Boolean
}

/**
 * Strip every occupancy flag `Paper` currently exposes.
 */
internal object CargoClaims {
    private val all = listOf(OccupiedSlotsClaim, HasRecordClaim, HasBookClaim, HasBottleClaim)

    /**
     * Clone first.
     */
    fun cleared(data: BlockData): String {
        val clone = data.clone()
        for (claim in all) claim.clear(clone)
        return clone.asString
    }
}
