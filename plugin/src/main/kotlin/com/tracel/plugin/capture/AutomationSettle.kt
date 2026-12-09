package com.tracel.plugin.capture

import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.plugin.bukkit.item.toItemTotals
import com.tracel.plugin.services.TracelServices
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.inventory.Inventory

/**
 * What hoppers and droppers did, read a tick after the fact and booked together for one region.
 */
internal class AutomationSettle(
    private val services: TracelServices,
    private val capture: MaterialCapture,
    private val commits: CommitQueue,
) {
    private val settleBatches = ThreadLocal.withInitial { ArrayList<SettleBatch>() }

    private class SettleBatch(val anchor: Location, val holders: HashMap<HolderId, Inventory>) {
        var closed = false
    }

    /**
     * Books what automation really did to [inventories], read a tick later and diffed together.
     *
     * `Paper` fires the move event before it knows whether the item fits: a sorter's filter hopper or a
     * dropper facing a full chest fires it every attempt and moves nothing. Diffing after the fact books
     * only what moved, and a chain that moved in one tick pairs up as moves, not burns and mints.
     */
    fun settleLater(at: Location, cause: CauseKind, inventories: Map<HolderId, Inventory>) {
        val open = settleBatches.get()
        open.removeIf { synchronized(it) { it.closed } }
        for (candidate in open) {
            if (!runCatching { Bukkit.isOwnedByCurrentRegion(candidate.anchor) }.getOrDefault(false)) continue
            synchronized(candidate) {
                if (!candidate.closed) {
                    candidate.holders.putAll(inventories)
                    return
                }
            }
        }
        val batch = SettleBatch(at.clone(), HashMap(inventories))
        open += batch
        val ticket = services.capturing.pendingCaptures.owed()
        val scheduled = runCatching {
            Bukkit.getRegionScheduler().runDelayed(services.plugin, at, {
                try {
                    val holders = synchronized(batch) {
                        batch.closed = true
                        HashMap(batch.holders)
                    }
                    settle(holders, cause)
                } finally {
                    services.capturing.pendingCaptures.done(ticket)
                }
            }, 1L)
        }.isSuccess
        if (!scheduled) {
            open.remove(batch)
            services.capturing.pendingCaptures.done(ticket)
        }
    }

    private fun settle(batch: Map<HolderId, Inventory>, cause: CauseKind) {
        val totals = batch.mapValues { [_, inventory] -> inventory.toItemTotals() }
        val epochMillis = System.currentTimeMillis()
        if (totals.keys.all { services.capturing.differ.seeded(it) }) {
            val deltas = totals.entries.flatMap { [holder, now] -> services.capturing.differ.diffIfSeeded(holder, now).orEmpty() }
            capture.many(cause, null, deltas, epochMillis)
            return
        }
        commits.committing("$cause settle of ${totals.size} holders") {
            val deltas = totals.entries.flatMap { [holder, now] -> services.capturing.differ.diff(holder, now) }
            if (deltas.isNotEmpty()) services.capturing.capture.record(deltas, epochMillis, cause, null)
        }
    }
}
