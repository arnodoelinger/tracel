package com.tracel.plugin.bukkit.ledger

import com.tracel.plugin.cartridges.cargo.BookshelfCargo
import com.tracel.plugin.cartridges.cargo.BrushableCargo
import com.tracel.plugin.cartridges.cargo.CampfireCargo
import com.tracel.plugin.cartridges.cargo.ChestHalfCargo
import com.tracel.plugin.cartridges.cargo.JukeboxCargo
import com.tracel.plugin.cartridges.cargo.LecternCargo
import org.bukkit.block.BlockState

/**
 * Cargo surfaces, most specific first.
 */
internal object CargoSurfaces {
    private val all: List<CargoSurface> = listOf(
        JukeboxCargo,
        LecternCargo,
        BookshelfCargo,
        ChestHalfCargo,
        TileHolderCargo,
        CampfireCargo,
        BrushableCargo,
    )

    /**
     * @return the slots this tile owns, or `null` if none.
     */
    fun of(state: BlockState): CargoSlots? {
        for (surface in all) surface.of(state)?.let { return it }
        return null
    }
}
