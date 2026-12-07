package com.tracel.plugin.command.action.support

import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.result.Res
import com.tracel.api.result.getOrElse
import com.tracel.plugin.api.read.HistoryRows
import com.tracel.plugin.command.args.lookup.LAST_PAGE
import com.tracel.plugin.command.args.lookup.ParsedLookupArgs
import com.tracel.plugin.command.presenter.LookupPresenter
import com.tracel.plugin.command.presenter.line.ChangeLinePresenter
import com.tracel.plugin.command.presenter.line.LineStack
import com.tracel.plugin.util.units.MILLIS_PER_HOUR
import com.tracel.plugin.util.units.MILLIS_PER_MINUTE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Lookup search.
 */
internal class LookupSearch(
    private val reads: HistoryReads,
    private val rows: HistoryRows,
    private val queries: List<HistoryQuery>,
    val parsed: ParsedLookupArgs,
    val flushed: Boolean,
    @Volatile private var late: Deferred<Unit>?,
    private val scope: CoroutineScope,
    private val oldest: Long,
) {
    private val lock = Mutex()
    private val ready = ArrayList<LineStack>()
    private var pass: LookupPass? = null
    private var ahead: Job? = null
    private var watch: Job? = null
    private var reopen = false
    private var distrust = false
    private var check = LookupCheck(rows, reads.actorFacts(), queries, parsed, CHECK_PAGES.toLong() * PAGE)
    private var counted: Deferred<Res<Long, HistoryReadError>> = count(check)

    @Volatile
    var stacks = -1L; private set

    @Volatile
    private var touched = System.currentTimeMillis()

    /** What the sender sees of the page asked for: [page] of [total], the search counted to [stacks]. */
    class View(val page: Int, val rows: List<LineStack>, val total: Int, val stacks: Long, val more: Boolean)

    /**
     * What an export holds: its lines, and whether there were more than
     * it was willing to take.
     */
    class Export(val lines: List<String>, val more: Boolean)

    /**
     * Page [asked], or the last one for [LAST_PAGE].
     *
     * Never before the count: every page says how many there are.
     */
    suspend fun page(asked: Int): Res<View, HistoryReadError> {
        touch()
        val view = lock.withLock {
            known()?.let { return Res.Err(it) }
            if (asked == LAST_PAGE || asked >= pagesOf(stacks)) {
                settleLate()
                known()?.let { return Res.Err(it) }
            }
            val page = if (asked == LAST_PAGE) pagesOf(stacks) else if (asked > pagesOf(stacks)) 1 else asked
            shown(page).getOrElse { return Res.Err(it) }
        }
        readAhead()
        return Res.Ok(view)
    }

    /**
     * What an export of the whole search holds, [cap] lines at most,
     * read on its own: nothing of it is kept.
     */
    suspend fun export(cap: Int): Res<Export, HistoryReadError> {
        touch()
        late?.let { pending -> if (!pending.isCompleted) withTimeoutOrNull(EXPORT_WAIT) { pending.join() } }
        val lines = ArrayList<String>()
        val walk = LookupPass(reads, queries, parsed, 0, cap) { lines += ChangeLinePresenter.plain(it) }
        while (!walk.finished) walk.step()?.let { return Res.Err(it) }
        return Res.Ok(Export(lines, walk.truncated))
    }

    /** Stops reading and lets go of what was read. */
    fun close() {
        counted.cancel()
        ahead?.cancel()
        watch?.cancel()
        scope.launch { lock.withLock { release() } }
    }

    private fun count(walk: LookupCheck): Deferred<Res<Long, HistoryReadError>> = scope.async {
        walk.run().also { got -> if (got is Res.Ok && stacks < 0 && walk === check) stacks = got.value }
    }

    // Under the lock: a walk that reaches the end cancels the count with the answer in hand, a late flush starts anew
    private suspend fun known(): HistoryReadError? {
        if (stacks >= 0) return null
        counted.join()
        return if (stacks >= 0) null else HistoryReadError.Failed("the search could not be counted")
    }

    private suspend fun shown(page: Int): Res<View, HistoryReadError> {
        (val first, val second) = rowsOf(page).getOrElse { return Res.Err(it) }
        if (first.isEmpty()) return rescued(page)
        return Res.Ok(View(page, first, pagesOf(stacks), stacks, second))
    }

    private fun touch() {
        touched = System.currentTimeMillis()
        if (watch?.isActive == true) return
        watch = scope.launch {
            while (isActive) {
                delay(IDLE_CHECK)
                if (System.currentTimeMillis() - touched < IDLE.inWholeMilliseconds) continue
                lock.withLock { release() }
                return@launch
            }
        }
    }

    private fun release() {
        ahead?.cancel()
        ahead = null
        ready.clear()
        ready.trimToSize()
        pass = null
    }

    private suspend fun rescued(page: Int): Res<View, HistoryReadError> {
        distrust = true
        var at = page
        while (true) {
            val rows = ArrayList<LineStack>(PAGE + 1)
            val walk = LookupPass(reads, queries, parsed, (at - 1) * PAGE, PAGE + 1) { rows += it }
            while (!walk.finished) walk.step()?.let { return Res.Err(it) }
            if (rows.isNotEmpty() || at == 1) {
                if (walk.finished && !walk.truncated) stacks = walk.stacked
                return Res.Ok(View(at, rows.take(PAGE), pagesOf(stacks), stacks, rows.size > PAGE))
            }
            // It ended before the page: what it made is all there is
            stacks = walk.stacked
            at = minOf(at - 1, pagesOf(stacks))
        }
    }

    private suspend fun tail(need: Int): List<LineStack>? {
        if (need !in 1..TAIL_MAX) return null
        val now = System.currentTimeMillis()
        var empty = oldest
        var held = oldest
        while (!holds(held + TAIL_STEP_MILLIS).also { if (it == null) return null }!!) {
            held += TAIL_STEP_MILLIS
            empty = held
            if (held > now) return null
        }
        held += TAIL_STEP_MILLIS
        while (held - empty > MILLIS_PER_MINUTE) {
            val mid = (empty + held) / 2
            if (holds(mid) ?: return null) held = mid else empty = mid
        }
        var edge = held + TAIL_MARGIN_MILLIS
        while (edge < now) {
            val region = ArrayList<LineStack>()
            val below = below(edge)
            val walk = LookupPass(reads, below, parsed, 0, TAIL_REGION) { region += it }
            while (!walk.finished) if (walk.step() != null) return null
            if (walk.truncated) return null
            val last = region.takeLast(need)
            if (last.size == need && last.all { it.first.visit == null && it.first.millis < edge - MILLIS_PER_MINUTE }) return last
            edge = held + (edge - held) * 2
        }
        return null
    }

    private fun below(edge: Long): List<HistoryQuery> = queries.map { query ->
        query.copy(until = Instant.ofEpochMilli(minOf(edge - 1, query.until?.toEpochMilli() ?: Long.MAX_VALUE)))
    }

    private suspend fun holds(edge: Long): Boolean? {
        for (query in below(edge)) when (val got = reads.history(query).page(null, 1)) {
            is Res.Err -> return null
            is Res.Ok -> if (got.value.records.isNotEmpty()) return true
        }
        return false
    }

    private suspend fun rowsOf(page: Int): Res<Pair<List<LineStack>, Boolean>, HistoryReadError> {
        val start = (page - 1) * PAGE
        val known = stacks
        if (!distrust && known >= 0 && known - start <= TAIL_MAX && ready.size < start + PAGE) {
            tail((known - start).toInt())?.let { return Res.Ok(it.take(PAGE) to (page < pagesOf(known))) }
        }
        if (start + PAGE + 1 > MAX_STACKS) return far(start)
        fill(start + PAGE + 1)?.let { return Res.Err(it) }
        val rows = ready.subList(minOf(ready.size, start), minOf(ready.size, start + PAGE)).toList()
        return Res.Ok(rows to (ready.size > start + PAGE))
    }

    private suspend fun far(start: Int): Res<Pair<List<LineStack>, Boolean>, HistoryReadError> {
        val from = if (distrust) null else check.points.lastOrNull { it.emitted <= start }
        val rows = ArrayList<LineStack>(PAGE + 1)
        val walk = LookupPass(reads, queries, parsed, (start - (from?.base ?: 0L)).toInt(), PAGE + 1, from) { rows += it }
        while (!walk.finished) walk.step()?.let { return Res.Err(it) }
        return Res.Ok(rows.take(PAGE) to (rows.size > PAGE))
    }

    private suspend fun fill(rows: Int): HistoryReadError? {
        val read = pass ?: LookupPass(reads, queries, parsed, 0, MAX_STACKS) { ready += it }.also { pass = it }
        if (reopen) {
            reopen = false
            read.reopen()
        }
        while (ready.size < rows && !read.finished) read.step()?.let { return it }
        if (read.finished && !read.truncated && stacks < 0 && late == null) {
            stacks = read.stacked
            counted.cancel()
        }
        return null
    }

    private suspend fun settleLate() {
        val pending = late ?: return
        if (!pending.isCompleted) withTimeoutOrNull(LATE_WAIT) { pending.join() }
        if (!pending.isCompleted) return
        late = null
        reopen = true
        counted.cancel()
        stacks = -1
        check = LookupCheck(rows, reads.actorFacts(), queries, parsed, CHECK_PAGES.toLong() * PAGE)
        counted = count(check)
    }

    private fun readAhead() {
        if (ahead?.isActive == true) return
        ahead = scope.launch {
            while (isActive) {
                val more = lock.withLock {
                    val read = pass ?: return@withLock false
                    if (read.finished || read.records >= AHEAD_RECORDS) return@withLock false
                    read.step() == null
                }
                if (!more) return@launch
                if (System.currentTimeMillis() - touched > IDLE.inWholeMilliseconds) return@launch
                yield()
            }
        }
    }

    private fun pagesOf(stacks: Long): Int = maxOf(1L, (stacks + PAGE - 1) / PAGE).toInt()

    companion {
        private const val MAX_STACKS = 5_000
        private const val CHECK_PAGES = 8
        private const val TAIL_MAX = 4 * LookupPresenter.LOOKUP_PAGE
        private const val TAIL_REGION = 20_000
        private const val TAIL_STEP_MILLIS = MILLIS_PER_HOUR
        private const val TAIL_MARGIN_MILLIS = 2 * MILLIS_PER_MINUTE
        private const val AHEAD_RECORDS = 20_000L
        private val LATE_WAIT = 1.seconds
        private val EXPORT_WAIT = 30.seconds
        private val IDLE = 5.minutes
        private val IDLE_CHECK = 30.seconds

        const val PAGE: Int = LookupPresenter.LOOKUP_PAGE
    }
}
