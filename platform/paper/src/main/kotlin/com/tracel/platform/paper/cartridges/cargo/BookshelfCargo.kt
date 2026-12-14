package com.tracel.platform.paper.cartridges.cargo

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.ledger.CargoSlots
import com.tracel.platform.paper.bukkit.ledger.CargoSurface
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.ChiseledBookshelf
import org.bukkit.block.data.type.ChiseledBookshelf as ChiseledBookshelfData
import org.bukkit.inventory.ItemStack

/**
 * Chiseled bookshelf cargo.
 *
 * @see ChiseledBookshelf
 */
internal object BookshelfCargo : CargoSurface {
    override fun of(state: BlockState): CargoSlots? {
        if (state !is ChiseledBookshelf) return null
        return BookshelfHeld(state)
    }

    /**
     * Sync bookshelf cargo.
     */
    @Suppress("UsePropertyAccessSyntax")
    fun sync(block: Block) {
        val state = runCatching { block.getState(false) }.getOrNull() as? ChiseledBookshelf ?: return
        runCatching { state.setLastInteractedSlot(-1) }.orLog(Tried.ITEMS)
    }
}

private class BookshelfHeld(private val shelf: ChiseledBookshelf) : CargoSlots {
    override val size: Int get() = live().inventory.size.coerceAtLeast(occupiedSlots())

    override fun get(slot: Int): ItemStack? = live().inventory.getItem(slot)

    override fun set(slot: Int, stack: ItemStack?) {
        live().inventory.setItem(slot, stack ?: ItemStack.empty())
    }

    private fun live(): ChiseledBookshelf {
        if (!shelf.isPlaced) return shelf
        return (shelf.block.getState(false) as? ChiseledBookshelf) ?: shelf
    }

    private fun occupiedSlots(): Int {
        val data = live().blockData as? ChiseledBookshelfData ?: return 0
        return data.maximumOccupiedSlots
    }
}

/**
 * Books in a chiseled bookshelf.
 *
 * @see ChiseledBookshelf
 */
internal object ChiseledBookshelfCapture {
    fun skipTileExtras(state: BlockState): Boolean = state is ChiseledBookshelf
}
