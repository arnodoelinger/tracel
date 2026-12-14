package com.tracel.platform.paper.bukkit.ledger

import org.bukkit.block.BlockState

/**
 * Slots this tile owns, or none.
 *
 * First match wins. A break only drops what died with this block — the merged
 * double-chest inventory here would dump the other half onto the floor.
 */
internal fun interface CargoSurface {
    /**
     * @return the slots this tile owns, or `null` if none.
     */
    fun of(state: BlockState): CargoSlots?
}
