package com.tracel.storage.chrono

import com.tracel.storage.StorageUnit
import com.tracel.storage.chrono.capsule.CapsuleView
import com.tracel.storage.chrono.query.CapsuleSource
import com.tracel.storage.chrono.query.Spot
import com.tracel.storage.codec.Tag
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.nio.ByteOrder

private val LONG_LE = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN)

/**
 * Capsules as the store keeps them, merged and not yet merged, read through one unit's snapshot.
 */
internal class StoredCapsules(
    private val unit: StorageUnit,
    private val onRead: (Tile) -> Unit = {},
    private val fragmentTiles: FragmentTiles? = null,
) : CapsuleSource {
    override fun tile(tile: Tile, lane: Lane, visit: (CapsuleView) -> Boolean) {
        onRead(tile)
        if (fragmentTiles?.mayHold(unit, tile, lane) == false) {
            unit.scan(ChronoKeys.capsules(tile, lane)).use { capsules ->
                while (capsules.next()) if (!visit(lane.open(capsules.value()))) return
            }
            return
        }
        unit.scan(ChronoKeys.fragments(tile, lane)).use { fragments ->
            unit.scan(ChronoKeys.capsules(tile, lane)).use { capsules ->
                var haveFragment = fragments.next()
                var haveCapsule = capsules.next()
                while (haveFragment || haveCapsule) {
                    val fragmentLast = if (haveFragment) Tag.CHRONO_FRAGMENT.long(fragments, 4) else Long.MIN_VALUE
                    val capsuleLast = if (haveCapsule) Tag.CHRONO_CAPSULE.long(capsules, 4) else Long.MIN_VALUE
                    if (haveFragment && (!haveCapsule || fragmentLast >= capsuleLast)) {
                        if (!visit(lane.open(fragments.value()))) return
                        haveFragment = fragments.next()
                    } else {
                        if (!visit(lane.open(capsules.value()))) return
                        haveCapsule = capsules.next()
                    }
                }
            }
        }
    }

    override fun actor(actor: Int, lane: Lane, since: Long, visit: (Tile, CapsuleView) -> Boolean) {
        val fragments = allFragments(lane).filter { actor in it.second.trackIds }
        walk(fragments, since, visit) { emit ->
            unit.scan(Tag.CHRONO_TRACK[actor]).use { cursor ->
                while (cursor.next()) {
                    if (Tag.CHRONO_TRACK.u8(cursor, 5) != lane.id) continue
                    val last = Tag.CHRONO_TRACK.long(cursor, 1)
                    val tile = Tile.of(
                        Tag.CHRONO_TRACK.int(cursor, 2),
                        Tag.CHRONO_TRACK.int(cursor, 3),
                        Tag.CHRONO_TRACK.int(cursor, 4)
                    )
                    if (since != Long.MIN_VALUE && endedBefore(since, unit.get(ChronoKeys.time(last, tile, lane)))) continue
                    val value = unit.get(ChronoKeys.capsule(tile, lane, last)) ?: continue
                    if (!emit(tile, lane.open(value))) return@walk
                }
            }
        }
    }

    override fun recent(lane: Lane, since: Long, visit: (Tile, CapsuleView) -> Boolean) {
        walk(allFragments(lane), since, visit) { emit ->
            unit.scan(Tag.CHRONO_TIME.prefix).use { cursor ->
                while (cursor.next()) {
                    if (Tag.CHRONO_TIME.u8(cursor, 4) != lane.id || endedBefore(since, cursor.value())) continue
                    val last = Tag.CHRONO_TIME.long(cursor, 0)
                    val tile = Tile.of(
                        Tag.CHRONO_TIME.int(cursor, 1),
                        Tag.CHRONO_TIME.int(cursor, 2),
                        Tag.CHRONO_TIME.int(cursor, 3)
                    )
                    val value = unit.get(ChronoKeys.capsule(tile, lane, last)) ?: continue
                    if (!emit(tile, lane.open(value))) return@walk
                }
            }
        }
    }

    /**
     * Every fragment on [lane], anywhere, newest first.
     */
    fun allFragments(lane: Lane): List<Pair<Tile, CapsuleView>> {
        val out = ArrayList<Pair<Tile, CapsuleView>>()
        val tiles = fragmentTiles?.of(unit, lane)
        if (tiles != null) {
            for (tile in tiles) unit.scan(ChronoKeys.fragments(tile, lane)).use { cursor ->
                while (cursor.next()) out += tile to lane.open(cursor.value())
            }
            out.sortByDescending { it.second.lastSeq }
            return out
        }
        unit.scan(Tag.CHRONO_FRAGMENT.prefix).use { cursor ->
            while (cursor.next()) {
                if (Tag.CHRONO_FRAGMENT.u8(cursor, 3) != lane.id) continue
                val tile = Tile.of(
                    Tag.CHRONO_FRAGMENT.int(cursor, 0),
                    Tag.CHRONO_FRAGMENT.int(cursor, 1),
                    Tag.CHRONO_FRAGMENT.int(cursor, 2)
                )
                out += tile to lane.open(cursor.value())
            }
        }
        out.sortByDescending { it.second.lastSeq }
        return out
    }

    /**
     * Every capsule and fragment on [lane], or only those [actor] is in,
     * as spots for a walk to open later.
     */
    fun spots(lane: Lane, actor: Int?, out: MutableList<Spot>) {
        eachFragment(lane) { tile, last, view -> if (actor == null || actor in view.trackIds) out += Spot(lane, tile, last, true, view) }
        if (actor == null) {
            unit.scan(Tag.CHRONO_TIME.prefix).use { cursor ->
                while (cursor.next()) {
                    if (Tag.CHRONO_TIME.u8(cursor, 4) != lane.id) continue
                    val tile = Tile.of(Tag.CHRONO_TIME.int(cursor, 1), Tag.CHRONO_TIME.int(cursor, 2), Tag.CHRONO_TIME.int(cursor, 3))
                    spotOf(lane, tile, Tag.CHRONO_TIME.long(cursor, 0), cursor.value())?.let { out += it }
                }
            }
            return
        }
        unit.scan(Tag.CHRONO_TRACK[actor]).use { cursor ->
            while (cursor.next()) {
                if (Tag.CHRONO_TRACK.u8(cursor, 5) != lane.id) continue
                val last = Tag.CHRONO_TRACK.long(cursor, 1)
                val tile = Tile.of(Tag.CHRONO_TRACK.int(cursor, 2), Tag.CHRONO_TRACK.int(cursor, 3), Tag.CHRONO_TRACK.int(cursor, 4))
                spotOf(lane, tile, last, unit.get(ChronoKeys.time(last, tile, lane)))?.let { out += it }
            }
        }
    }

    /**
     * Every capsule and fragment of [tile] on [lane], as spots.
     */
    fun spots(tile: Tile, lane: Lane, out: MutableList<Spot>) {
        onRead(tile)
        if (fragmentTiles?.mayHold(unit, tile, lane) != false) {
            unit.scan(ChronoKeys.fragments(tile, lane)).use { cursor ->
                while (cursor.next()) out += Spot(lane, tile, Tag.CHRONO_FRAGMENT.long(cursor, 4), true, lane.open(cursor.value()))
            }
        }
        unit.scan(ChronoKeys.capsules(tile, lane)).use { cursor ->
            while (cursor.next()) out += Spot(lane, tile, Tag.CHRONO_CAPSULE.long(cursor, 4), false, lane.open(cursor.value()))
        }
    }

    private inline fun eachFragment(lane: Lane, visit: (Tile, Long, CapsuleView) -> Unit) {
        val tiles = fragmentTiles?.of(unit, lane)
        if (tiles != null) {
            for (tile in tiles) unit.scan(ChronoKeys.fragments(tile, lane)).use { cursor ->
                while (cursor.next()) visit(tile, Tag.CHRONO_FRAGMENT.long(cursor, 4), lane.open(cursor.value()))
            }
            return
        }
        unit.scan(Tag.CHRONO_FRAGMENT.prefix).use { cursor ->
            while (cursor.next()) {
                if (Tag.CHRONO_FRAGMENT.u8(cursor, 3) != lane.id) continue
                val tile = Tile.of(Tag.CHRONO_FRAGMENT.int(cursor, 0), Tag.CHRONO_FRAGMENT.int(cursor, 1), Tag.CHRONO_FRAGMENT.int(cursor, 2))
                visit(tile, Tag.CHRONO_FRAGMENT.long(cursor, 4), lane.open(cursor.value()))
            }
        }
    }

    private fun endedBefore(since: Long, time: MemorySegment?): Boolean =
        time != null && time.byteSize() >= ChronoKeys.TIME_SPANNED && time.get(LONG_LE, ChronoKeys.TIME_MAX_AT) < since

    private fun spotOf(lane: Lane, tile: Tile, last: Long, time: MemorySegment?): Spot? {
        if (time != null && time.byteSize() >= ChronoKeys.TIME_SPANNED) {
            return Spot(lane, tile, last, false, time.get(LONG_LE, ChronoKeys.TIME_MIN_AT), time.get(LONG_LE, ChronoKeys.TIME_MAX_AT))
        }
        return Spot(lane, tile, last, false, lane.open(unit.get(ChronoKeys.capsule(tile, lane, last)) ?: return null))
    }

    private inline fun walk(
        all: List<Pair<Tile, CapsuleView>>,
        since: Long,
        crossinline visit: (Tile, CapsuleView) -> Boolean,
        capsules: (emit: (Tile, CapsuleView) -> Boolean) -> Unit,
    ) {
        val fragments = all.filter { it.second.maxMillis >= since }
        var f = 0
        var stopped = false
        capsules { tile, capsule ->
            if (capsule.maxMillis < since) return@capsules true
            while (f < fragments.size && fragments[f].second.lastSeq > capsule.lastSeq) {
                val [ft, fc] = fragments[f++]
                if (!visit(ft, fc)) {
                    stopped = true
                    return@capsules false
                }
            }
            if (!visit(tile, capsule)) {
                stopped = true
                false
            } else {
                true
            }
        }
        if (stopped) return
        while (f < fragments.size) {
            val [ft, fc] = fragments[f++]
            if (!visit(ft, fc)) return
        }
    }
}
