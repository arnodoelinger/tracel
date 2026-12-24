package com.tracel.engine.capture.material

import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks the last known contents of each watched holder and turns "here's what it looks like
 * now" into deltas. Capture diffs contents, it never interprets clicks, drags or hotbar swaps.
 */
public class SnapshotDiffer(
    private val baseline: suspend (HolderId) -> Map<ItemKey, Long> = { emptyMap() },
) {
    private val snapshots = ConcurrentHashMap<HolderId, Map<ItemKey, Long>>()

    /**
     * Deltas of [current] against what [holder] looked like last time ([baseline] the first time).
     * Remembers [current].
     */
    public suspend fun diff(holder: HolderId, current: Map<ItemKey, Long>): List<HolderDelta> =
        diffIfSeeded(holder, current) ?: run {
            val base = baseline(holder)
            val prior = snapshots.put(holder, current)
            deltasBetween(
                holder = holder,
                previous = prior ?: base,
                current = current,
                fromGap = prior == null,
            )
        }

    /**
     * [diff] for a holder that already has a snapshot. Safe to call from a region thread.
     *
     * @return `null` when the holder has never been diffed and needs a ledger read.
     */
    public fun diffIfSeeded(holder: HolderId, current: Map<ItemKey, Long>): List<HolderDelta>? =
        snapshots.replace(holder, current)?.let {
            deltasBetween(
                holder = holder,
                previous = it,
                current = current,
                fromGap = false,
            )
        }

    /**
     * Whether [holder] has a snapshot [diffIfSeeded] would accept.
     */
    public fun seeded(holder: HolderId): Boolean = snapshots.containsKey(holder)

    /**
     * Takes [current] as [holder]'s contents without reporting deltas, for changes `Tracel` made
     * itself. [diff] would consult [baseline] and reconcile a gap a rollback closed on purpose.
     */
    public fun rebaseline(holder: HolderId, current: Map<ItemKey, Long>) {
        snapshots[holder] = current
    }

    /**
     * For a holder that stopped being watched (unloaded, deleted).
     */
    public fun forget(holder: HolderId) {
        snapshots.remove(holder)
    }

    /**
     * Applies a change already known from event fields (a drop, a pickup) to the snapshot.
     * Never reads [baseline]: this runs on the event's thread.
     *
     * A holder with no snapshot is left alone: the baseline the next [diff] reads already
     * carries the move, and counting it twice minted every block placed since a rejoin.
     */
    public fun adjust(holder: HolderId, itemKey: ItemKey, delta: Long) {
        snapshots.computeIfPresent(holder) { _, totals ->
            val updated = (totals.getOrDefault(itemKey, 0L) + delta).coerceAtLeast(0L)
            if (updated == 0L) totals - itemKey else totals + (itemKey to updated)
        }
    }

    /**
     * Forgets every snapshot.
     */
    public fun forgetAll() {
        snapshots.clear()
    }

    private fun deltasBetween(
        holder: HolderId,
        previous: Map<ItemKey, Long>,
        current: Map<ItemKey, Long>,
        fromGap: Boolean,
    ): List<HolderDelta> {
        val deltas = ArrayList<HolderDelta>()
        fun changed(key: ItemKey, delta: Long) {
            if (delta == 0L) return
            deltas += HolderDelta(
                holder = holder,
                itemKey = key,
                delta = delta,
                fromGap = fromGap,
            )
        }
        for ([key, had] in previous) changed(key, (current[key] ?: 0L) - had)
        for ([key, has] in current) if (key !in previous) changed(key, has)
        return deltas
    }
}
