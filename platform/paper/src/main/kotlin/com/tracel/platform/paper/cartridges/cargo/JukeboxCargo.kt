package com.tracel.platform.paper.cartridges.cargo

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.ledger.CargoSlots
import com.tracel.platform.paper.bukkit.ledger.CargoSurface
import com.tracel.platform.paper.bukkit.world.push
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.block.BlockState
import org.bukkit.block.Jukebox
import org.bukkit.inventory.ItemStack

/**
 * Jukebox cargo (disc).
 *
 * @see Jukebox
 */
internal object JukeboxCargo : CargoSurface {
    override fun of(state: BlockState): CargoSlots? {
        if (state !is Jukebox) return null
        return JukeboxHeld(state)
    }
}

/**
 * Jukebox record.
 *
 * @see Jukebox
 */
@Suppress("UsePropertyAccessSyntax")
internal object JukeboxRecord {
    // Warning: never Inventory.clear a jukebox snapshot.
    // That calls JukeboxSongPlayer.stop and NPEs when the copy has no level.
    fun clear(state: BlockState): Boolean {
        if (state !is Jukebox) return false
        state.setRecord(ItemStack.empty())
        return true
    }
}

private class JukeboxHeld(private val state: Jukebox) : CargoSlots {
    override val size: Int get() = 1

    override fun get(slot: Int): ItemStack? {
        if (slot != 0) return null
        val box = live()
        real(box.inventory.getItem(0))?.let { return it }
        real(box.record)?.let { return it }
        return null
    }

    @Suppress("UsePropertyAccessSyntax")
    override fun set(slot: Int, stack: ItemStack?) {
        if (slot != 0) return
        val record = stack ?: ItemStack.empty()
        val box = live()
        runCatching { box.stopPlaying() }.orLog(Tried.BLOCK)
        box.setRecord(record)
        if (!box.isPlaced) return
        box.push()
    }

    private fun live(): Jukebox {
        if (!state.isPlaced) return state
        return (state.block.getState(false) as? Jukebox) ?: state
    }

    private fun real(stack: ItemStack?): ItemStack? =
        stack?.takeUnless { it.isEmpty || it.type.isAir }
}
