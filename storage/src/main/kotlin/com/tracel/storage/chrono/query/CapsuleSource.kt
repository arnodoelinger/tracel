package com.tracel.storage.chrono.query

import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.capsule.CapsuleView
import java.util.*

/**
 * Where capsules live, as a reader sees them: by tile, by actor, by recency, one lane at a time.
 */
interface CapsuleSource {
    /**
     * Capsules of [tile] on [lane], newest first.
     */
    fun tile(tile: Tile, lane: Lane, visit: (CapsuleView) -> Boolean)

    /**
     * Capsules on [lane] that [actor] has a change in, with a change at or after [since],
     * newest first, each once.
     */
    fun actor(actor: Int, lane: Lane, since: Long = Long.MIN_VALUE, visit: (Tile, CapsuleView) -> Boolean)

    /**
     * Every capsule on [lane] with a change at or after [since], newest first.
     */
    fun recent(lane: Lane, since: Long = Long.MIN_VALUE, visit: (Tile, CapsuleView) -> Boolean)

    companion {
        val EMPTY: CapsuleSource = MemoryCapsules()
    }
}

/**
 * A [CapsuleSource] on the heap.
 */
class MemoryCapsules : CapsuleSource {
    private class Entry(val tile: Tile, val capsule: CapsuleView)

    private val byTile = HashMap<Pair<Long, Lane>, TreeMap<Long, CapsuleView>>()
    private val byLast = HashMap<Lane, TreeMap<Long, Entry>>()

    fun add(tile: Tile, capsule: CapsuleView) {
        byTile.getOrPut(tile.packed to capsule.lane) { TreeMap() }[capsule.lastSeq] = capsule
        byLast.getOrPut(capsule.lane) { TreeMap() }[capsule.lastSeq] = Entry(tile, capsule)
    }

    val size: Int get() = byLast.values.sumOf { it.size }

    override fun tile(tile: Tile, lane: Lane, visit: (CapsuleView) -> Boolean) {
        val all = byTile[tile.packed to lane] ?: return
        for (capsule in all.descendingMap().values) if (!visit(capsule)) return
    }

    override fun actor(actor: Int, lane: Lane, since: Long, visit: (Tile, CapsuleView) -> Boolean) =
        recent(lane, since) { tile, capsule -> actor !in capsule.trackIds || visit(tile, capsule) }

    override fun recent(lane: Lane, since: Long, visit: (Tile, CapsuleView) -> Boolean) {
        for (e in byLast[lane]?.descendingMap()?.values ?: return) {
            if (e.capsule.maxMillis >= since && !visit(e.tile, e.capsule)) return
        }
    }
}
