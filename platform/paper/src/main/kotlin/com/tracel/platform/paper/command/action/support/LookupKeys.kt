package com.tracel.platform.paper.command.action.support

import com.tracel.api.history.ActorFacts
import com.tracel.api.history.HistoryCursor
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryRecord
import com.tracel.api.result.Res
import com.tracel.api.result.getOrElse
import com.tracel.engine.log.lookup.WorldRows
import com.tracel.engine.rollback.job.RolledAt
import com.tracel.platform.paper.api.read.ApiConversions
import com.tracel.platform.paper.api.read.Lean
import com.tracel.platform.paper.api.read.LeanReads
import com.tracel.platform.paper.api.read.Row
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.command.presenter.line.LineKey
import com.tracel.platform.paper.command.presenter.line.Stackable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * The stack keys of a lookup.
 */
internal class LookupKeys(
    private val rows: LeanReads,
    private val facts: ActorFacts,
    private val queries: List<HistoryQuery>,
    parsed: ParsedLookupArgs,
    from: List<HistoryCursor?> = emptyList(),
) {
    private val lines = LookupLines(parsed, facts)
    private val lanes = queries.mapIndexed { n, query -> Lane(query, from.getOrNull(n)) }

    /**
     * Where each query has been read to, as a feed of its histories would say it.
     */
    fun cursors(): List<HistoryCursor?> = lanes.map { if (it.any) HistoryCursor(it.lastMillis, it.lastSeq) else null }

    /**
     * Keys of at least [units] more rows into [out]; `false` once the walk is over.
     */
    suspend fun next(units: Int, out: Keys): Res<Boolean, HistoryReadError> {
        var taken = 0
        while (taken < units) {
            var best: Lane? = null
            for (lane in lanes) {
                lane.ready()?.let { return Res.Err(it) }
                if (lane.ended) continue
                if (best == null || lane.newer(best)) best = lane
            }
            best ?: return Res.Ok(false)
            best.take(out)
            taken++
        }
        return Res.Ok(true)
    }

    /**
     * What a batch of keys is.
     */
    class Keys(capacity: Int) {
        var size = 0; private set
        var millis = LongArray(capacity); private set
        var keys = arrayOfNulls<Any>(capacity); private set
        var visits = LongArray(capacity); private set
        var flags = ByteArray(capacity); private set
        var last = Long.MIN_VALUE
        var units = 0; private set
        var starts = IntArray(capacity); private set

        fun begin() {
            if (units == starts.size) starts = starts.copyOf(units * 2)
            starts[units++] = size
        }

        fun add(millis: Long, key: Any, visit: Long?, counted: Boolean, pairs: Boolean) {
            if (size == this.millis.size) grow()
            this.millis[size] = millis
            keys[size] = key
            visits[size] = visit ?: 0
            flags[size] = ((if (visit != null) VISIT else 0) or (if (counted) COUNTED else 0) or (if (pairs) PAIRS else 0)).toByte()
            size++
        }

        /**
         * Key [i], in [line]: one line read again and again, for whoever copies what it keeps.
         */
        fun at(i: Int, line: Line): Line {
            line.millis = millis[i]
            line.key = keys[i]!!
            val f = flags[i].toInt()
            line.visit = if (f and VISIT != 0) visits[i] else null
            line.counted = f and COUNTED != 0
            line.pairs = f and PAIRS != 0
            return line
        }

        private fun grow() {
            val cap = millis.size * 2
            millis = millis.copyOf(cap)
            keys = keys.copyOf(cap)
            visits = visits.copyOf(cap)
            flags = flags.copyOf(cap)
        }
    }

    /**
     * A [Stackable] for the stacker to read, and forget.
     */
    class Line : Stackable {
        override var millis = 0L
        override var key: Any = Unit
        override var visit: Long? = null
        override var counted = false
        override var pairs = false
    }

    private inner class Lane(private val query: HistoryQuery, private val start: HistoryCursor?) {
        private var lean: Lean? = null
        private var world: WorldRows? = null
        private var rolled: RolledAt = RolledAt { RolledAt.NOT }
        private var w = 0
        private var worldDone = false
        private var ahead: Deferred<Pair<WorldRows, RolledAt>?>? = null
        private var rest: List<Made>? = null
        private var r = 0
        private var restDone = false
        private val plain = KinMemo()
        private val rolledBack = KinMemo()
        private var headMillis = 0L
        private var headSeq = 0L
        private var headWorld = false

        private inner class Made(val millis: Long, val seq: Long, val records: List<HistoryRecord>)

        var any = start != null; private set
        var lastMillis = start?.millis ?: 0L; private set
        var lastSeq = start?.seq ?: 0L; private set

        val ended: Boolean get() = worldDone && restDone

        fun newer(other: Lane): Boolean =
            headMillis > other.headMillis || (headMillis == other.headMillis && headSeq > other.headSeq)

        /**
         * Fills what ran out and finds the head; an error if a read failed.
         */
        suspend fun ready(): HistoryReadError? {
            val lean = lean ?: rows.lean(query, start).getOrElse { return it }.also { lean = it }
            if (!worldDone && w >= (world?.size ?: 0)) {
                val got = (ahead ?: fetch(lean)).await()
                ahead = null
                if (got == null) {
                    worldDone = true
                } else {
                    world = got.first
                    rolled = got.second
                    w = 0
                    ahead = fetch(lean)
                }
            }
            if (!restDone && r >= (rest?.size ?: 0)) {
                val got = lean.rest.next(REST_ASK)
                if (got.isEmpty()) restDone = true else rest = made(lean, got).also { r = 0 }
                if (!restDone && rest!!.isEmpty()) return ready()
            }
            val world = world
            val worldHas = !worldDone && world != null && w < world.size
            val restHas = !restDone && r < rest!!.size
            headWorld = when {
                worldHas && restHas -> {
                    val unit = rest!![r]
                    val m = world.millis[w]
                    m > unit.millis || (m == unit.millis && world.seq[w] > unit.seq)
                }

                else -> worldHas
            }
            if (headWorld) {
                headMillis = world!!.millis[w]
                headSeq = world.seq[w]
            } else if (restHas) {
                headMillis = rest!![r].millis
                headSeq = rest!![r].seq
            }
            return null
        }

        fun take(out: Keys) {
            out.begin()
            if (headWorld) takeWorld(out) else takeRest(out)
            any = true
            lastMillis = headMillis
            lastSeq = headSeq
            out.last = headMillis
        }

        private fun takeWorld(out: Keys) {
            val world = world!!
            val i = w++
            val at = rolled.at(world.seq[i])
            if (!world.hasKin(i)) {
                val record = ApiConversions.record(world.change(i), query, at.takeIf { it != RolledAt.NOT }) ?: return
                for (key in lines.keys(listOf(record))) out.add(key.millis, key.key, key.visit, key.counted, key.pairs)
                return
            }
            val memo = if (at == RolledAt.NOT) plain else rolledBack
            val a = world.kin[2 * i]
            val b = world.kin[2 * i + 1]
            val known = memo.get(a, b) ?: keyOf(world, i, at).also { memo.put(a, b, it) }
            if (known !is LineKey) return
            out.add(world.millis[i], known.key, known.visit, known.counted, known.pairs)
        }

        private fun keyOf(world: WorldRows, i: Int, at: Long): Any {
            val record = ApiConversions.record(world.change(i), query, at.takeIf { it != RolledAt.NOT }) ?: return HIDDEN
            val keys = lines.keys(listOf(record))
            check(keys.size <= 1) { "A world record made ${keys.size} lines." }
            return keys.firstOrNull() ?: HIDDEN
        }

        private fun takeRest(out: Keys) {
            val unit = rest!![r++]
            for (key in lines.keys(unit.records)) out.add(key.millis, key.key, key.visit, key.counted, key.pairs)
        }

        private suspend fun made(lean: Lean, got: List<Row>): List<Made> {
            val seqs = got.mapNotNull(Row::rollable)
            val marks = if (seqs.isEmpty()) emptyMap() else lean.rolledRecords.of(seqs)
            val out = ArrayList<Made>(got.size)
            val all = ArrayList<HistoryRecord>()
            for (row in got) {
                val records = when (row) {
                    is Row.Txn -> ApiConversions.records(row.transaction, query, lean.items, marks)
                    is Row.Event -> listOf(ApiConversions.record(row.event))
                    is Row.World -> listOfNotNull(ApiConversions.record(row.change, query, marks))
                }
                if (records.isEmpty()) continue
                out += Made(row.cursor.millis, row.cursor.seq, records)
                all += records
            }
            facts.learn(all)
            return out
        }

        private fun fetch(lean: Lean): Deferred<Pair<WorldRows, RolledAt>?> = AHEAD.async {
            val world = lean.world ?: return@async null
            val got = world.next(WORLD_ASK).firstOrNull() ?: return@async null
            got to lean.rolledRecords.at(got.seq.copyOf(got.size))
        }
    }

    /**
     * Keys by kin, two longs each: open addressing, nothing boxed.
     */
    private class KinMemo {
        private var a = LongArray(INITIAL)
        private var b = LongArray(INITIAL)
        private var values = arrayOfNulls<Any>(INITIAL)
        private var size = 0

        fun get(x: Long, y: Long): Any? {
            val mask = values.size - 1
            var i = slot(x, y, mask)
            while (true) {
                val got = values[i] ?: return null
                if (a[i] == x && b[i] == y) return got
                i = (i + 1) and mask
            }
        }

        fun put(x: Long, y: Long, value: Any) {
            if ((size + 1) * 2 > values.size) grow()
            place(x, y, value)
            size++
        }

        private fun place(x: Long, y: Long, value: Any) {
            val mask = values.size - 1
            var i = slot(x, y, mask)
            while (values[i] != null) i = (i + 1) and mask
            a[i] = x
            b[i] = y
            values[i] = value
        }

        private fun grow() {
            val oldA = a
            val oldB = b
            val old = values
            a = LongArray(old.size * 2)
            b = LongArray(old.size * 2)
            values = arrayOfNulls(old.size * 2)
            for (i in old.indices) old[i]?.let { place(oldA[i], oldB[i], it) }
        }

        private fun slot(x: Long, y: Long, mask: Int): Int {
            var h = x * -7046029254386353131L + y
            h = (h xor (h ushr 32)) * -4658895280553007687L
            return (h xor (h ushr 29)).toInt() and mask
        }

        companion {
            private const val INITIAL = 1024
        }
    }

    companion {
        private const val WORLD_ASK = 16_384
        private const val REST_ASK = 4096
        private const val VISIT = 1
        private const val COUNTED = 2
        private const val PAIRS = 4

        // A kin whose rows the pages never show
        private val HIDDEN = Any()

        // One thread reads the world ahead for every count: the server needs the rest
        private val AHEAD = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    }
}
