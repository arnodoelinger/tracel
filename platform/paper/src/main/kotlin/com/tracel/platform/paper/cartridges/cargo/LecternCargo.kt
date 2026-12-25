package com.tracel.platform.paper.cartridges.cargo

import com.tracel.engine.common.io.orLog
import com.tracel.platform.common.capture.material.LecternPages
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.ledger.CargoSlots
import com.tracel.platform.paper.bukkit.ledger.CargoSurface
import com.tracel.platform.paper.bukkit.world.push
import org.bukkit.block.BlockState
import org.bukkit.block.Lectern
import org.bukkit.inventory.ItemStack
import org.bukkit.block.data.type.Lectern as LecternData

/**
 * Lectern cargo (book).
 *
 * @see Lectern
 */
internal object LecternCargo : CargoSurface {
    override fun of(state: BlockState): CargoSlots? {
        if (state !is Lectern) return null
        return LecternHeld(state)
    }
}

private class LecternHeld(private val lectern: Lectern) : CargoSlots {
    override val size: Int get() = 1

    override fun get(slot: Int): ItemStack? {
        if (slot != 0) return null
        val book = lectern.inventory.getItem(0)
        return book.takeUnless { it == null || it.isEmpty || it.type.isAir }
    }

    override fun set(slot: Int, stack: ItemStack?) {
        if (slot != 0) return
        val book = stack != null && !stack.isEmpty && !stack.type.isAir
        if (!book && lectern.isPlaced) LecternPages.left(lectern.toBlockPos(), lectern.page)
        lectern.inventory.setItem(0, stack ?: ItemStack.empty())
        val data = lectern.blockData as? LecternData ?: return
        data.setHasBook(book)
        lectern.blockData = data
        if (!lectern.isPlaced) return
        lectern.push()
        // Putting a book in opens it at page one
        val page = if (book) LecternPages.take(lectern.toBlockPos()) ?: return else return
        runCatching { (lectern.block.getState(false) as? Lectern)?.page = page }.orLog(Tried.BLOCK)
    }
}
