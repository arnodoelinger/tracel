package com.tracel.storage.chrono.query

import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.capsule.Capsule
import com.tracel.storage.chrono.capsule.CapsuleView

/**
 * One capsule of a tile's history as a walk sees it.
 */
internal class Piece(val capsule: CapsuleView) {
    private var decoded: Rows? = null

    val firstSeq: Long get() = capsule.firstSeq
    val lastSeq: Long get() = capsule.lastSeq
    val minMillis: Long get() = capsule.minMillis
    val maxMillis: Long get() = capsule.maxMillis
    val blocks: Capsule? get() = capsule as? Capsule

    /**
     * Every row, in ascending sequence.
     *
     * Decoded once.
     */
    fun rows(): Rows = decoded ?: capsule.rows().also { decoded = it }
}

/**
 * Gathers pieces from the source, in the order and up to the age a question needs.
 *
 * Age is asked of every capsule: a high number does not make one recent, nor a low one old.
 */
internal class Gatherer(private val source: CapsuleSource) {
    /**
     * Every piece of [tile] on [lane] with a change at or after [since], oldest first.
     */
    fun tile(tile: Tile, lane: Lane, since: Long): List<Piece> {
        val out = ArrayList<Piece>()
        source.tile(tile, lane) { capsule ->
            if (capsule.maxMillis >= since) out += Piece(capsule)
            true
        }
        out.sortBy { it.firstSeq }
        return out
    }

    /**
     * What [tile] finds, for every tile there is, in one go over the source.
     */
    fun byTile(lane: Lane, since: Long): Map<Tile, List<Piece>> {
        val out = HashMap<Tile, ArrayList<Piece>>()
        source.recent(lane, since) { tile, capsule -> out.getOrPut(tile) { ArrayList() }.add(Piece(capsule)) }
        for (pieces in out.values) pieces.sortBy { it.firstSeq }
        return out
    }

    /**
     * Pieces anywhere on [lane] that [actor] has a change in, or every piece with [actor] `null`,
     * with a change at or after [since], newest first.
     */
    fun walk(actor: Int?, lane: Lane, since: Long): List<Pair<Tile, Piece>> {
        val out = ArrayList<Pair<Tile, Piece>>()
        val visit = { tile: Tile, capsule: CapsuleView -> out.add(tile to Piece(capsule)) }
        if (actor == null) source.recent(lane, since, visit) else source.actor(actor, lane, since, visit)
        return out
    }
}
