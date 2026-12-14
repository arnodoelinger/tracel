package com.tracel.platform.paper.bukkit.ledger

import com.tracel.platform.paper.cartridges.cargo.BookshelfCargo
import com.tracel.platform.paper.cartridges.cargo.BrushableCargo
import com.tracel.platform.paper.cartridges.cargo.CampfireCargo
import com.tracel.platform.paper.cartridges.cargo.ChestHalfCargo
import com.tracel.platform.paper.cartridges.cargo.JukeboxCargo
import com.tracel.platform.paper.cartridges.cargo.LecternCargo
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
