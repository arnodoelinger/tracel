package com.tracel.storage.chrono

import com.tracel.storage.StorageUnit
import com.tracel.storage.codec.Tag
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Fragment tiles.
 */
internal class FragmentTiles {
    private class Mark(val stamp: Long, val emptiedAt: Long)

    private val lanes = Array(Lane.entries.size) { ConcurrentHashMap<Long, Mark>() }
    private val stamps = AtomicLong()

    @Volatile
    private var known = false

    /**
     * A fragment of [tile] on [lane] is about to be written.
     */
    fun staged(tile: Tile, lane: Lane) {
        lanes[lane.id][tile.packed] = Mark(stamps.incrementAndGet(), FULL)
    }

    /**
     * What [emptied] compares against: read it inside the unit that merges [tile].
     */
    fun stamp(tile: Tile, lane: Lane): Long = lanes[lane.id][tile.packed]?.stamp ?: 0L

    /**
     * A merge that took every fragment of [tile] on [lane] has committed; [stamp] is what it read.
     */
    fun emptied(tile: Tile, lane: Lane, stamp: Long) {
        val now = System.nanoTime()
        lanes[lane.id].computeIfPresent(tile.packed) { _, mark ->
            if (mark.stamp == stamp && mark.emptiedAt == FULL) Mark(mark.stamp, now) else mark
        }
    }

    /**
     * Learns every fragment the store holds; until then every walk scans them all.
     */
    fun learn(unit: StorageUnit) {
        unit.scan(Tag.CHRONO_FRAGMENT.prefix).use { cursor ->
            while (cursor.next()) {
                val tile = Tile.of(
                    Tag.CHRONO_FRAGMENT.int(cursor, 0),
                    Tag.CHRONO_FRAGMENT.int(cursor, 1),
                    Tag.CHRONO_FRAGMENT.int(cursor, 2),
                )
                lanes[Tag.CHRONO_FRAGMENT.u8(cursor, 3)].putIfAbsent(tile.packed, Mark(stamps.incrementAndGet(), FULL))
            }
        }
        known = true
    }

    /**
     * The store was replaced under us: walk everything until [learn] has read it again.
     */
    fun forget() {
        known = false
    }

    /**
     * The tiles [unit] may see fragments of on [lane], or `null` when only a scan of them all can tell.
     */
    fun of(unit: StorageUnit, lane: Lane): List<Tile>? {
        if (!fresh(unit)) return null
        val now = System.nanoTime()
        val out = ArrayList<Tile>()
        val marks = lanes[lane.id]
        for ([packed, mark] in marks) {
            when {
                mark.emptiedAt == FULL || mark.emptiedAt - unit.openedAt > 0 -> out += Tile(packed)
                now - mark.emptiedAt > GRACE_NANOS -> marks.remove(packed, mark)
            }
        }
        return out
    }

    /**
     * Whether [unit] may see a fragment of [tile] on [lane].
     */
    fun mayHold(unit: StorageUnit, tile: Tile, lane: Lane): Boolean {
        if (!fresh(unit)) return true
        val mark = lanes[lane.id][tile.packed] ?: return false
        return mark.emptiedAt == FULL || mark.emptiedAt - unit.openedAt > 0
    }

    // An unmarked tile stays out of sight for GRACE_NANOS; a unit opened within half of that is sure to have it
    private fun fresh(unit: StorageUnit): Boolean = known && System.nanoTime() - unit.openedAt < GRACE_NANOS / 2

    companion {
        private const val FULL = Long.MAX_VALUE
        private const val GRACE_NANOS = 120_000_000_000L
    }
}
