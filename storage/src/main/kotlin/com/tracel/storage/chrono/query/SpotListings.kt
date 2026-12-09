package com.tracel.storage.chrono.query

import com.tracel.storage.StorageUnit

/**
 * Spot lists kept between walks: listing everywhere scans the whole time index, and every page jump of a lookup
 * would pay it again.
 */
internal class SpotListings {
    private val lock = Any()
    private val listed = LinkedHashMap<Any, Listed>(16, 0.75f, true)
    private val added = ArrayDeque<Added>()

    private class Listed(val spots: List<Spot>, val openedAt: Long, var addedLow: Long)

    private class Added(val at: Long, val minMillis: Long)

    /**
     * What [key] lists for a walk below [below] on [unit]: kept,
     * unless [fresh] or stale; [make] lists anew.
     */
    fun list(key: Any, unit: StorageUnit, below: Long, fresh: Boolean, make: () -> List<Spot>): List<Spot> {
        if (!fresh) synchronized(lock) {
            val kept = listed[key]
            if (kept != null && kept.addedLow >= below && System.nanoTime() - kept.openedAt < KEEP_NANOS) return kept.spots
        }
        val spots = make()
        synchronized(lock) {
            if (added.size == ADDED_KEPT && added.first().at > unit.openedAt) return spots
            var low = Long.MAX_VALUE
            for (write in added) if (write.at >= unit.openedAt) low = minOf(low, write.minMillis)
            listed[key] = Listed(spots, unit.openedAt, low)
            if (listed.size > LISTS_KEPT) listed.remove(listed.keys.first())
        }
        return spots
    }

    /**
     * A write landed rows as old as [minMillis].
     */
    fun added(minMillis: Long) = synchronized(lock) {
        val now = System.nanoTime()
        added += Added(now, minMillis)
        if (added.size > ADDED_KEPT) added.removeFirst()
        for (kept in listed.values) kept.addedLow = minOf(kept.addedLow, minMillis)
    }

    /**
     * The store was replaced: nothing kept lists it.
     */
    fun forget() = synchronized(lock) { listed.clear() }

    companion {
        private const val LISTS_KEPT = 8
        private const val ADDED_KEPT = 1024
        private const val KEEP_NANOS = 120_000_000_000L
    }
}
