package com.tracel.platform.paper.capture

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.ledger.CargoSlots
import com.tracel.platform.paper.services.TracelServices
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import java.util.concurrent.ConcurrentHashMap

/**
 * Which slot a container's stacks sit in, written down whenever it changes.
 */
internal class SlotLayouts(private val services: TracelServices, private val commits: CommitQueue) {
    private val lastSeenSlots = ConcurrentHashMap<HolderId, Map<Int, Pair<ItemKey, Long>>>()

    /**
     * Captures the layout of occupied slots in a cargo container and records it for
     * the given holder.
     */
    fun capture(holder: HolderId, cargo: CargoSlots) = capture(holder, cargo.size, cargo::get)

    /**
     * The same for a plain [inventory].
     */
    fun capture(holder: HolderId, inventory: Inventory) {
        val contents = inventory.contents
        capture(holder, contents.size) { contents[it] }
    }

    private fun capture(holder: HolderId, size: Int, stackAt: (Int) -> ItemStack?) {
        val slots = buildMap {
            for (slot in 0 until size) {
                val stack = stackAt(slot) ?: continue
                if (stack.isEmpty || stack.type.isAir) continue
                put(slot, stack.toItemKey() to stack.amount.toLong())
            }
        }
        if (lastSeenSlots.put(holder, slots) == slots) return
        val epochMillis = System.currentTimeMillis()
        commits.committing("container slots at $holder") { services.storage.containerSlots.record(holder, epochMillis, slots) }
    }
}
