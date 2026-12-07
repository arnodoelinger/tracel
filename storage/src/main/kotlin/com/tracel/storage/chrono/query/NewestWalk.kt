package com.tracel.storage.chrono.query

import com.tracel.storage.StorageUnit
import com.tracel.storage.chrono.ChronoKeys
import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.capsule.Capsule
import com.tracel.storage.chrono.capsule.CapsuleView
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ForkJoinPool

private const val CHUNK = 4096
private const val OPEN_AHEAD = 16
private val GONE = Any()

internal class Spot(
    val lane: Lane,
    val tile: Tile,
    val last: Long,
    val fragment: Boolean,
    val minMillis: Long,
    val maxMillis: Long,
) {
    constructor(lane: Lane, tile: Tile, last: Long, fragment: Boolean, view: CapsuleView) :
            this(lane, tile, last, fragment, view.minMillis, view.maxMillis)

    fun key(): ByteArray = if (fragment) ChronoKeys.fragment(tile, lane, last) else ChronoKeys.capsule(tile, lane, last)

    val id: Any get() = Triple(lane, tile.packed, if (fragment) last.inv() else last)
}

internal class Hit(val lane: Lane, val tile: Tile, val rows: Rows, val r: Int) {
    val millis: Long get() = rows.millis[r]
    val seq: Long get() = rows.seq[r]
}

internal class NewestWalk(
    private val spots: (unit: StorageUnit, fresh: Boolean, below: Long) -> List<Spot>,
    private val sieve: Sieve,
    private val worth: (CapsuleView) -> Boolean = { true },
    private val keep: ((Tile, Rows, Int) -> Boolean)? = null,
    belowMillis: Long = Long.MAX_VALUE,
    belowSeq: Long = Long.MAX_VALUE,
) {
    private var lastMillis = belowMillis
    private var lastSeq = belowSeq
    private var fenceMillis = belowMillis
    private var fenceSeq = belowSeq
    private var queue: PriorityQueue<Node>? = null
    private var relist = false
    private var upcoming: Array<Spot> = emptyArray()
    private var opened = 0
    private val opening = ArrayDeque<CompletableFuture<Any?>>()

    var given: Long = 0; private set

    fun interface Sink {
        fun take(lane: Lane, tile: Tile, rows: Rows, r: Int)
    }

    fun next(unit: StorageUnit, max: Int): List<Hit> {
        val out = ArrayList<Hit>(minOf(max, CHUNK))
        next(unit, max) { lane, tile, rows, r -> out += Hit(lane, tile, rows, r) }
        return out
    }

    fun next(unit: StorageUnit, max: Int, sink: Sink): Int {
        var n = 0
        var nodes = queue ?: list(unit, relist)
        while (n < max) {
            when (val node = nodes.poll() ?: break) {
                is Run -> while (true) {
                    node.give(sink)
                    n++
                    lastMillis = node.millis
                    lastSeq = node.seq
                    if (!node.advance()) break
                    val top = nodes.peek()
                    if (n >= max || (top != null && node > top)) {
                        nodes += node
                        break
                    }
                }

                is Pending -> {
                    openAhead(unit)
                    val got = try {
                        opening.removeFirst().join()
                    } catch (failure: CompletionException) {
                        throw failure.cause ?: failure
                    }
                    if (got === GONE) {
                        nodes = list(unit, true)
                        continue
                    }
                    (got as Node?)?.let { nodes += it }
                    if (++opened < upcoming.size) nodes += Pending(upcoming[opened])
                    openAhead(unit)
                }

                is Rest -> {
                    node.piece.run(node.chunk)?.let { nodes += it }
                    node.piece.rest(node.chunk + 1)?.let { nodes += it }
                }
            }
        }
        given += n
        return n
    }

    fun reopen() {
        queue = null
        relist = true
    }

    private fun list(unit: StorageUnit, fresh: Boolean): PriorityQueue<Node> {
        fenceMillis = lastMillis
        fenceSeq = lastSeq
        relist = false
        val kept = ArrayList<Spot>()
        val seen = HashSet<Any>()
        for (spot in spots(unit, fresh, fenceMillis)) {
            if (spot.maxMillis < sieve.since || spot.minMillis > sieve.until || spot.minMillis > fenceMillis) continue
            if (seen.add(spot.id)) kept += spot
        }
        kept.sortByDescending { it.maxMillis }
        upcoming = kept.toTypedArray()
        opened = 0
        opening.clear()
        val nodes = PriorityQueue<Node>()
        if (upcoming.isNotEmpty()) nodes += Pending(upcoming[0])
        queue = nodes
        return nodes
    }

    private fun openAhead(unit: StorageUnit) {
        while (opening.size < OPEN_AHEAD && opened + opening.size < upcoming.size) {
            val spot = upcoming[opened + opening.size]
            val bytes = unit.get(spot.key())
            opening += if (bytes == null) {
                CompletableFuture.completedFuture(GONE)
            } else {
                val copy = MemorySegment.ofArray(bytes.toArray(ValueLayout.JAVA_BYTE))
                CompletableFuture.supplyAsync({ open(spot, copy) }, ForkJoinPool.commonPool())
            }
        }
    }

    private fun below(rows: Rows, r: Int): Boolean {
        val millis = rows.millis[r]
        return millis < fenceMillis || (millis == fenceMillis && rows.seq[r] < fenceSeq)
    }

    private fun open(spot: Spot, bytes: MemorySegment): Node? {
        val view = spot.lane.open(bytes)
        if (!worth(view)) return null
        val opened = if (view is Capsule) Sealed.of(this, spot, view) else Loose.of(this, spot, view)
        return opened?.rest(0)
    }

    // region nodes

    private sealed class Node : Comparable<Node> {
        abstract val millis: Long
        abstract val seq: Long

        // Newest first
        override fun compareTo(other: Node): Int {
            val mine = millis
            val theirs = other.millis
            if (mine != theirs) return theirs.compareTo(mine)
            return other.seq.compareTo(seq)
        }
    }

    private class Pending(val spot: Spot) : Node() {
        override val millis: Long get() = spot.maxMillis
        override val seq: Long get() = Long.MAX_VALUE
    }

    private class Rest(val piece: Opened, val chunk: Int, override val millis: Long) : Node() {
        override val seq: Long get() = Long.MAX_VALUE
    }

    private class Run private constructor(
        private val spot: Spot,
        private val rows: Rows,
        private val order: IntArray,
        private var at: Int,
    ) : Node() {
        override var millis: Long = rows.millis[order[at]]; private set
        override var seq: Long = rows.seq[order[at]]; private set

        fun give(sink: Sink) = sink.take(spot.lane, spot.tile, rows, order[at])

        fun advance(): Boolean {
            if (++at >= order.size) return false
            val r = order[at]
            millis = rows.millis[r]
            seq = rows.seq[r]
            return true
        }

        companion {
            fun of(walk: NewestWalk, spot: Spot, rows: Rows, from: Int, to: Int): Run? {
                val picked = IntArray(to - from)
                var n = 0
                val keep = walk.keep
                for (r in from until to) {
                    picked[n] = r
                    n += if (walk.below(rows, r) && (keep == null || keep(spot.tile, rows, r))) 1 else 0
                }
                if (n == 0) return null
                return Run(spot, rows, newestFirst(rows, picked, n), 0)
            }

            // Rows come in sequence order, which is time order nearly always
            private fun newestFirst(rows: Rows, picked: IntArray, n: Int): IntArray {
                var ordered = true
                for (j in 1 until n) if (rows.millis[picked[j]] < rows.millis[picked[j - 1]]) {
                    ordered = false
                    break
                }
                if (!ordered) {
                    var low = Long.MAX_VALUE
                    for (j in 0 until n) low = minOf(low, rows.millis[picked[j]])
                    val keys = LongArray(n) { j -> ((rows.millis[picked[j]] - low) shl 21) or j.toLong() }
                    keys.sort()
                    val sorted = IntArray(n) { picked[(keys[it] and 0x1FFFFF).toInt()] }
                    sorted.copyInto(picked)
                }
                return IntArray(n) { picked[n - 1 - it] }
            }
        }
    }

    // endregion

    // region pieces

    private abstract class Opened(val walk: NewestWalk, val spot: Spot, private val bounds: LongArray) {
        val chunks: Int get() = bounds.size

        fun rest(chunk: Int): Rest? = if (chunk < chunks) Rest(this, chunk, bounds[chunk]) else null

        abstract fun run(chunk: Int): Run?
    }

    private class Sealed(
        walk: NewestWalk,
        spot: Spot,
        private val capsule: Capsule,
        private val admitted: CapsuleScan.Admitted,
        bounds: LongArray,
    ) : Opened(walk, spot, bounds) {
        override fun run(chunk: Int): Run? {
            val to = admitted.size - chunk * CHUNK
            val from = maxOf(0, to - CHUNK)
            val rows = capsule.materialize(
                admitted.at.copyOfRange(from, to), to - from, null, null, null, null, admitted.stateBits,
            ) ?: return null
            return Run.of(walk, spot, rows, 0, rows.size)
        }

        companion {
            fun of(walk: NewestWalk, spot: Spot, capsule: Capsule): Sealed? {
                val millis = capsule.millis()
                val admitted = CapsuleScan.admitted(capsule, spot.tile, walk.sieve, millis) ?: return null
                return Sealed(walk, spot, capsule, admitted, bounds(admitted.size) { millis[admitted.at[it]] })
            }
        }
    }

    private class Loose(walk: NewestWalk, spot: Spot, private val rows: Rows, bounds: LongArray) :
        Opened(walk, spot, bounds) {
        override fun run(chunk: Int): Run? {
            val to = rows.size - chunk * CHUNK
            return Run.of(walk, spot, rows, maxOf(0, to - CHUNK), to)
        }

        companion {
            fun of(walk: NewestWalk, spot: Spot, view: CapsuleView): Loose? {
                val rows = CapsuleScan.select(Piece(view), spot.tile, walk.sieve) ?: return null
                return Loose(walk, spot, rows, bounds(rows.size) { rows.millis[it] })
            }
        }
    }

    // endregion
}

private inline fun bounds(size: Int, millis: (Int) -> Long): LongArray {
    val chunks = (size + CHUNK - 1) / CHUNK
    val prefix = LongArray(size)
    var high = Long.MIN_VALUE
    for (i in 0 until size) {
        high = maxOf(high, millis(i))
        prefix[i] = high
    }
    return LongArray(chunks) { k -> prefix[size - 1 - k * CHUNK] }
}
