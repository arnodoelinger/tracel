package com.tracel.platform.common.api.history

import com.tracel.api.history.HistoryCursor
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.HistoryScan
import com.tracel.api.history.ScanPage
import com.tracel.api.result.Result
import com.tracel.api.result.getOrElse
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescue
import com.tracel.engine.log.lookup.WorldRows
import com.tracel.engine.rollback.job.RolledAt
import com.tracel.platform.common.api.ApiConversions
import com.tracel.platform.common.monitoring.Telemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * [HistoryScan] over the logs: the world as ids, a record only for the first row of its kin.
 */
internal class LogScan(
    private val rows: HistoryRows,
    private val query: HistoryQuery,
    private val start: HistoryCursor?,
    private val learn: suspend (List<Row>) -> Unit,
) : HistoryScan {
    private var lean: Lean? = null
    private var world: WorldRows? = null
    private var rolled: RolledAt = RolledAt { RolledAt.NOT }
    private var w = 0
    private var worldDone = false
    private var ahead: Deferred<Pair<WorldRows, RolledAt>?>? = null
    private var rest: List<Made> = emptyList()
    private var r = 0
    private var restDone = false
    private val plain = KinMemo()
    private val rolledBack = KinMemo()

    private class Made(val millis: Long, val seq: Long, val records: List<HistoryRecord>)

    private class Page {
        private val millis = LongArray(PAGE)
        private val seqs = LongArray(PAGE)
        private val shown = IntArray(PAGE)
        private val samples = ArrayList<List<HistoryRecord>>()

        var size = 0; private set

        fun sample(records: List<HistoryRecord>): Int {
            samples += records
            return samples.size - 1
        }

        fun add(at: Long, seq: Long, sample: Int) {
            millis[size] = at
            seqs[size] = seq
            shown[size++] = sample
        }

        fun done(): ScanPage? = if (size == 0) null else ScanPage(
            size = size,
            millis = millis,
            seqs = seqs,
            shown = shown,
            samples = samples,
        )
    }

    /**
     * What rows of one kin are shown as, `null` for ones the query never shows, and where [page] keeps it.
     */
    private class Kin(val records: List<HistoryRecord>?) {
        var page: Page? = null
        var sample = 0
    }

    /**
     * What is known by kin, two longs each: open addressing, nothing boxed.
     */
    private class KinMemo {
        private var a = LongArray(INITIAL)
        private var b = LongArray(INITIAL)
        private var values = arrayOfNulls<Kin>(INITIAL)
        private var size = 0

        fun get(x: Long, y: Long): Kin? {
            val mask = values.size - 1
            var i = slot(x, y, mask)
            while (true) {
                val got = values[i] ?: return null
                if (a[i] == x && b[i] == y) return got
                i = (i + 1) and mask
            }
        }

        fun put(x: Long, y: Long, value: Kin) {
            if ((size + 1) * 2 > values.size) grow()
            place(x, y, value)
            size++
        }

        private fun place(x: Long, y: Long, value: Kin) {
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

    override suspend fun next(): Result<ScanPage?, HistoryReadError> = rescue({ failure ->
        Telemetry.error(failure)
        Result.Error(HistoryReadError.Failed(failure.messageOrName()))
    }) {
        val lean = lean ?: rows.lean(query, start).getOrElse { return@rescue Result.Error(it) }.also { lean = it }
        var page: ScanPage? = null
        while (page == null && refill(lean)) page = take()
        Result.Ok(page)
    }

    private suspend fun refill(lean: Lean): Boolean {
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
        while (!restDone && r >= rest.size) {
            val got = lean.rest.next(REST_ASK)
            if (got.isEmpty()) restDone = true else rest = made(lean, got).also { r = 0 }
        }
        return !worldDone || !restDone
    }

    // Ends early where one of the logs has to be read again: only then is it known which row comes next
    private fun take(): ScanPage? {
        val out = Page()
        val world = world
        while (out.size < PAGE) {
            val worldHas = !worldDone && world != null && w < world.size
            val restHas = !restDone && r < rest.size
            if ((!worldHas && !worldDone) || (!restHas && !restDone)) break
            if (worldHas && (!restHas || newer(world, rest[r]))) {
                takeWorld(world, out)
            } else if (restHas) {
                val made = rest[r++]
                out.add(made.millis, made.seq, out.sample(made.records))
            } else {
                break
            }
        }
        return out.done()
    }

    private fun newer(world: WorldRows, made: Made): Boolean {
        val millis = world.millis[w]
        return millis > made.millis || (millis == made.millis && world.seq[w] > made.seq)
    }

    private fun takeWorld(world: WorldRows, out: Page) {
        val i = w++
        val at = rolled.at(world.seq[i])
        if (!world.hasKin(i)) {
            val record = record(world, i, at) ?: return
            out.add(world.millis[i], world.seq[i], out.sample(listOf(record)))
            return
        }
        val memo = if (at == RolledAt.NOT) plain else rolledBack
        val a = world.kin[2 * i]
        val b = world.kin[2 * i + 1]
        val kin = memo.get(a, b) ?: Kin(record(world, i, at)?.let(::listOf)).also { memo.put(a, b, it) }
        val records = kin.records ?: return
        if (kin.page !== out) {
            kin.page = out
            kin.sample = out.sample(records)
        }
        out.add(world.millis[i], world.seq[i], kin.sample)
    }

    private fun record(world: WorldRows, i: Int, at: Long): HistoryRecord? =
        ApiConversions.record(world.change(i), query, at.takeIf { it != RolledAt.NOT })

    private suspend fun made(lean: Lean, got: List<Row>): List<Made> {
        learn(got)
        val seqs = got.mapNotNull(Row::rollable)
        val marks = if (seqs.isEmpty()) emptyMap() else lean.rolledRecords.of(seqs)
        return got.mapNotNull { row ->
            val records = ApiConversions.records(row, query, lean.items, marks)
            if (records.isEmpty()) null else Made(row.cursor.millis, row.cursor.seq, records)
        }
    }

    private fun fetch(lean: Lean): Deferred<Pair<WorldRows, RolledAt>?> = AHEAD.async {
        val world = lean.world ?: return@async null
        val got = world.next(WORLD_ASK).firstOrNull() ?: return@async null
        got to lean.rolledRecords.at(got.seq.copyOf(got.size))
    }

    companion {
        private const val PAGE = 4096
        private const val WORLD_ASK = 16_384
        private const val REST_ASK = 4096

        // One thread reads the world ahead for every scan: the server needs the rest
        private val AHEAD = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    }
}
