package com.tracel.storage.chrono.capsule

import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.RowVisitor
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.bits.BitUnpack
import com.tracel.storage.chrono.bits.SegmentReader
import com.tracel.storage.chrono.bits.indexWidth
import java.lang.foreign.MemorySegment

/**
 * A block capsule.
 */
class Capsule(bytes: MemorySegment) : AbstractCapsule(bytes, Lane.BLOCKS, CapsuleKind.BLOCKS) {
    private val cellExtras: Extras by lazy { extrasOf(rowsToo = false) }
    private val extras: Extras by lazy { extrasOf(rowsToo = true) }

    override val timeline: Timeline get() = layout.timeline

    val hasExtras: Boolean get() = flags and FLAG_EXTRAS != 0
    val states: IntArray by lazy { palette(CapsuleSection.SUBJECTS) }
    val layout: Layout by lazy { Layout() }

    /**
     * The state every cell held before this capsule's first change to it, by cell index.
     */
    fun entries(out: IntArray = IntArray(cellCount)): IntArray =
        out.also { BitUnpack.mapped(bytes, layout.entryAt, layout.stateBits, cellCount, states, it) }

    /**
     * The state every cell held after this capsule's last change to it, by cell index.
     */
    fun exits(): IntArray {
        val cell = cellIndexes()
        val after = afterIndexes()
        val palette = states
        val out = IntArray(cellCount)
        for (k in 0 until rowCount) out[cell[k]] = palette[after[k]]
        return out
    }

    fun entryExtras(cellIndex: Int): ByteArray? = if (hasExtras) cellExtras.entry?.get(cellIndex) else null

    fun exitExtras(cellIndex: Int): ByteArray? = if (hasExtras) cellExtras.exit?.get(cellIndex) else null

    /**
     * The cell index of every row.
     */
    fun cellIndexes(): IntArray = layout.cell.cumulativeInts(bytes, rowCount, layout.cellFirst, signed = true)

    /**
     * The palette index of every row's cause.
     */
    fun actorIndexes(): IntArray = layout.actor.decode(bytes, rowCount)

    /**
     * The palette index of every row's kind.
     */
    fun kindIndexes(): IntArray = layout.kind.decode(bytes, rowCount)

    /**
     * The palette index of the state every row left its cell in.
     */
    fun afterIndexes(): IntArray = layout.after.decode(bytes, rowCount)

    /**
     * Where the state chain broke: row index in sequence order,
     * and the state the row really started from.
     */
    fun breaks(): Breaks = ChainTail.readBreaks(bytes, offset(CapsuleSection.TAIL), states)

    override fun rows(): Rows = materialize(null, 0, null, null, null, null, null)!!

    override fun eachRow(visit: RowVisitor) {
        val room = rooms.get()
        room.fit(rowCount, cellCount)
        val cellAt = layout.cell.cumulativeInts(bytes, rowCount, layout.cellFirst, signed = true, room.cells)
        val afterAt = layout.after.decode(bytes, rowCount, room.afters)
        val actorAt = layout.actor.decode(bytes, rowCount, room.actors)
        val kindAt = layout.kind.decode(bytes, rowCount, room.kinds)
        val seq = timeline.seq.cumulative(bytes, rowCount, firstSeq, signed = false, room.seqs)
        val clock = timeline.millis.cumulative(bytes, rowCount, minMillis + timeline.millisFirst, signed = true, room.millis)
        val keys = cells
        val actorOf = actors
        val kindOf = kinds
        walk(cellAt, afterAt, null, 0, null, extras = hasExtras, entries(room.states)) { k, before, after, beforeExtra, afterExtra ->
            visit.row(
                seq = seq[k],
                millis = clock[k],
                cell = keys[cellAt[k]],
                actor = actorOf[actorAt[k]],
                kind = kindOf[kindAt[k]],
                before = before,
                after = after,
                beforeExtras = beforeExtra,
                afterExtras = afterExtra,
            )
        }
        if (rowCount > KEPT_ROWS) rooms.remove()
    }

    /**
     * [selection] strictly increasing, or null for every row.
     * [stateBits] is the sieve mask over [states]; null admits every state.
     * Index columns already decoded by the caller are not decoded again.
     * Returns null when the sieve keeps nothing.
     */
    internal fun materialize(
        selection: IntArray?,
        kept: Int,
        cellIdx: IntArray?,
        actorIdx: IntArray?,
        kindIdx: IntArray?,
        millis: LongArray?,
        stateBits: LongArray?,
    ): Rows? {
        if (selection != null && kept == 0) return null
        val cellAt = cellIdx ?: cellIndexes()
        val afterAt = afterIndexes()
        val w = if (stateBits == null) {
            if (selection == null) rowCount else kept
        } else {
            var n = 0
            walk(cellAt, afterAt, selection, kept, stateBits, extras = false) { _, _, _, _, _ -> n++ }
            n
        }
        if (w == 0) {
            return if (selection == null && stateBits == null) {
                Rows(0, LongArray(0), LongArray(0), IntArray(0), IntArray(0), IntArray(0), IntArray(0), IntArray(0), null, null)
            } else {
                null
            }
        }

        val actorAt = actorIdx ?: actorIndexes()
        val kindAt = kindIdx ?: kindIndexes()
        val seqAll = seqs()
        val clock = millis ?: this.millis()
        val keys = cells
        val actorOf = actors
        val kindOf = kinds

        val seq = LongArray(w)
        val time = LongArray(w)
        val cell = IntArray(w)
        val actor = IntArray(w)
        val kind = IntArray(w)
        val before = IntArray(w)
        val after = IntArray(w)
        val beforeExtras = if (hasExtras) arrayOfNulls<ByteArray>(w) else null
        val afterExtras = if (hasExtras) arrayOfNulls<ByteArray>(w) else null
        var j = 0
        walk(cellAt, afterAt, selection, kept, stateBits, extras = hasExtras) { k, b, a, be, ae ->
            seq[j] = seqAll[k]
            time[j] = clock[k]
            cell[j] = keys[cellAt[k]]
            actor[j] = actorOf[actorAt[k]]
            kind[j] = kindOf[kindAt[k]]
            before[j] = b
            after[j] = a
            beforeExtras?.set(j, be)
            afterExtras?.set(j, ae)
            j++
        }
        return Rows(w, seq, time, cell, actor, kind, before, after, beforeExtras, afterExtras)
    }

    private fun admitsState(bits: LongArray, id: Int): Boolean {
        val i = states.binarySearch(id)
        return i >= 0 && (bits[i ushr 6] ushr i) and 1L != 0L
    }

    /**
     * One chain. [emit] sees only rows the sieve keeps, in ascending order.
     * [extras] is false on the counting pass: the admission result does not depend on it.
     */
    private inline fun walk(
        cellAt: IntArray,
        afterAt: IntArray,
        selection: IntArray?,
        kept: Int,
        stateBits: LongArray?,
        extras: Boolean,
        cur: IntArray = entries(),
        emit: (k: Int, before: Int, after: Int, beforeExtra: ByteArray?, afterExtra: ByteArray?) -> Unit,
    ) {
        val brk = breaks()
        val stateOf = states
        val ex = if (extras && hasExtras) this.extras else null
        val curExtras = if (ex != null) arrayOfNulls<ByteArray>(cellCount).also { ex.entry?.copyInto(it) } else null
        var nextBreak = 0
        var j = 0
        for (k in 0 until rowCount) {
            if (selection != null && j == kept) break
            val c = cellAt[k]
            val broken = nextBreak < brk.size && brk.rows[nextBreak] == k
            val take = if (selection == null) {
                true
            } else if (j < kept && selection[j] == k) {
                j++
                true
            } else {
                false
            }
            val a = stateOf[afterAt[k]]
            if (take) {
                val b = if (broken) brk.states[nextBreak] else cur[c]
                if (stateBits == null || admitsState(stateBits, b) || admitsState(stateBits, a)) {
                    val be = if (ex == null) null else if (broken) ex.breaks?.get(nextBreak) else curExtras?.get(c)
                    val ae = ex?.after?.get(k)
                    emit(k, b, a, be, ae)
                }
            }
            if (broken) nextBreak++
            cur[c] = a
            if (ex != null) curExtras?.set(c, ex.after?.get(k))
        }
    }

    private fun extrasOf(rowsToo: Boolean): Extras =
        if (!hasExtras) Extras.NONE else ChainTail.readExtras(
            bytes,
            offset(CapsuleSection.TAIL),
            cellCount,
            rowCount,
            rowsToo
        )

    inner class Layout internal constructor() {
        internal val timeline: Timeline

        val stateBits: Int = indexWidth(states.size)
        val actorBits: Int = indexWidth(actors.size)
        val kindBits: Int = indexWidth(kinds.size)

        val entryAt: Long = cellTable.second

        val cellFirst: Long
        val cell: Parts.Gaps
        val actor: Parts.Indexes
        val kind: Parts.Indexes
        val after: Parts.Indexes

        init {
            val tail = offset(CapsuleSection.TAIL)
            val r = SegmentReader(bytes, offset(CapsuleSection.ROWS))
            cellFirst = r.varint()
            cell = Parts.readGaps(r, rowCount)
            timeline = Timeline.read(r, rowCount)
            actor = Parts.readIndexes(r, rowCount, actorBits)
            kind = Parts.readIndexes(r, rowCount, kindBits)
            after = Parts.readIndexes(r, rowCount, stateBits)
            check(after.end == tail) { "Capsule rows end at ${after.end}, the tail starts at $tail." }
        }
    }

    companion {
        private val rooms = ThreadLocal.withInitial { Room() }
        private const val KEPT_ROWS = 1 shl 18

        const val FLAG_EXTRAS: Int = 1

        fun of(bytes: ByteArray): Capsule = Capsule(MemorySegment.ofArray(bytes))
    }

    private class Room {
        var cells = IntArray(0)
        var afters = IntArray(0)
        var actors = IntArray(0)
        var kinds = IntArray(0)
        var seqs = LongArray(0)
        var millis = LongArray(0)
        var states = IntArray(0)

        fun fit(rows: Int, cellCount: Int) {
            if (cellCount > states.size) states = IntArray(maxOf(cellCount, states.size * 2))
            if (rows <= cells.size) return
            val size = maxOf(rows, cells.size * 2)
            cells = IntArray(size)
            afters = IntArray(size)
            actors = IntArray(size)
            kinds = IntArray(size)
            seqs = LongArray(size)
            millis = LongArray(size)
        }
    }
}
