package com.tracel.platform.common.lookup

import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.result.Result
import com.tracel.api.result.getOrElse
import com.tracel.platform.common.command.flag.LAST_PAGE
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.lookup.line.ChangeLinePresenter
import com.tracel.platform.common.lookup.line.LineStack
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Lookup search.
 */
internal class LookupSearch(
    private val reads: HistoryReads,
    private val queries: List<HistoryQuery>,
    val parsed: ParsedLookupArgs,
    val flushed: Boolean,
    @Volatile private var late: Deferred<Unit>?,
    private val scope: CoroutineScope,
) {
    private val lock = Mutex()
    private val ready = ArrayList<LineStack>()
    private var pass: LookupPass? = null
    @Volatile
    private var held: Held? = null
    private var holding: Job? = null
    private var ahead: Job? = null
    private var watch: Job? = null
    private var reopen = false
    private var distrust = false
    private var check = LookupCheck(reads, reads.actorFacts(), queries, parsed, CHECK_PAGES.toLong() * PAGE)
    private var counted: Deferred<Result<Long, HistoryReadError>>

    @Volatile
    private var touched = System.currentTimeMillis()

    @Volatile
    var stacks = -1L; private set

    // The count runs at once and writes to stacks, so it starts last
    init {
        counted = count(check)
    }

    /**
     * What the sender sees of the page asked for: [page] of [total], the search counted to [stacks].
     */
    class View(val page: Int, val rows: List<LineStack>, val total: Int, val stacks: Long, val more: Boolean)

    private class Held(val start: Int, val rows: List<LineStack>, val ended: Boolean, val shown: Int) {
        val end: Int get() = start + rows.size

        fun covers(from: Int) = from >= start && (ended || from + PAGE < end)

        fun page(from: Int) = rows.drop(from - start).let { it.take(PAGE) to (it.size > PAGE) }

        fun at(from: Int) = Held(start, rows, ended, from)
    }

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
    suspend fun page(asked: Int): Result<View, HistoryReadError> {
        touch()
        val start = (asked - 1L) * PAGE
        held?.let { if (start in it.shown - HELD..it.shown + HELD && !it.covers(start.toInt())) holding?.join() }
        val view = lock.withLock {
            known()?.let { return Result.Error(it) }
            if (asked == LAST_PAGE || asked >= pagesOf(stacks)) {
                settleLate()
                known()?.let { return Result.Error(it) }
            }
            val page = if (asked == LAST_PAGE) pagesOf(stacks) else if (asked > pagesOf(stacks)) 1 else asked
            shown(page).getOrElse { return Result.Error(it) }
        }
        readAhead()
        return Result.Ok(view)
    }

    /**
     * What an export of the whole search holds in the language of [locale], [cap] lines at most,
     * read on its own: nothing of it is kept.
     */
    suspend fun export(cap: Int, locale: Locale): Result<Export, HistoryReadError> {
        touch()
        late?.let { pending -> if (!pending.isCompleted) withTimeoutOrNull(EXPORT_WAIT) { pending.join() } }
        val lines = ArrayList<String>()
        val walk = LookupPass(reads, queries, parsed, 0, cap) { lines += ChangeLinePresenter.plain(it, locale) }
        while (!walk.finished) walk.step()?.let { return Result.Error(it) }
        return Result.Ok(Export(lines, walk.truncated))
    }

    /**
     * Stops reading and lets go of what was read.
     */
    fun close() {
        counted.cancel()
        ahead?.cancel()
        holding?.cancel()
        watch?.cancel()
        scope.launch { lock.withLock { release() } }
    }

    private fun count(walk: LookupCheck): Deferred<Result<Long, HistoryReadError>> = scope.async {
        walk.run().also { got -> if (got is Result.Ok && stacks < 0 && walk === check) stacks = got.value }
    }

    // Under the lock: a walk that reaches the end cancels the count with the answer in hand, a late flush starts anew
    private suspend fun known(): HistoryReadError? {
        if (stacks >= 0) return null
        counted.join()
        return if (stacks >= 0) null else HistoryReadError.Failed("the search could not be counted")
    }

    private suspend fun shown(page: Int): Result<View, HistoryReadError> {
        (val first, val second) = rowsOf(page).getOrElse { return Result.Error(it) }
        if (first.isEmpty()) return rescued(page)
        return Result.Ok(View(page, first, pagesOf(stacks), stacks, second))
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
        holding?.cancel()
        ready.clear()
        ready.trimToSize()
        pass = null
        held = null
    }

    private suspend fun rescued(page: Int): Result<View, HistoryReadError> {
        distrust = true
        held = null
        var at = page
        while (true) {
            val rows = ArrayList<LineStack>(PAGE + 1)
            val walk = LookupPass(reads, queries, parsed, (at - 1) * PAGE, PAGE + 1) { rows += it }
            while (!walk.finished) walk.step()?.let { return Result.Error(it) }
            if (rows.isNotEmpty() || at == 1) {
                if (!walk.truncated) stacks = walk.stacked
                return Result.Ok(View(at, rows.take(PAGE), pagesOf(stacks), stacks, rows.size > PAGE))
            }
            // It ended before the page: what it made is all there is
            stacks = walk.stacked
            at = minOf(at - 1, pagesOf(stacks))
        }
    }

    // From what is kept when it is there or a step away; anything further is aimed at from the count's checkpoints
    private suspend fun rowsOf(page: Int): Result<Pair<List<LineStack>, Boolean>, HistoryReadError> {
        val start = (page - 1) * PAGE
        val need = start + PAGE + 1
        val kept = ready.size >= need || pass?.finished == true || need - ready.size <= NEAR_STACKS
        if (need > MAX_STACKS || !kept) return far(start)
        fill(need)?.let { return Result.Error(it) }
        val rows = ready.subList(minOf(ready.size, start), minOf(ready.size, start + PAGE)).toList()
        return Result.Ok(rows to (ready.size > start + PAGE))
    }

    private suspend fun far(start: Int): Result<Pair<List<LineStack>, Boolean>, HistoryReadError> {
        val got = held?.takeIf { it.covers(start) }?.at(start)
            ?: read(start, PAGE + 1).getOrElse { return Result.Error(it) }
        held = got
        return Result.Ok(got.page(start))
    }

    private suspend fun read(start: Int, count: Int): Result<Held, HistoryReadError> {
        var from = if (distrust) null else check.points.lastOrNull { it.emitted <= start }
        if (!distrust) {
            val aim = LookupAim(reads, reads.actorFacts(), queries, parsed, from, start.toLong())
            when (val got = aim.find()) {
                is Result.Error -> return got
                is Result.Ok -> got.value?.let { from = it }
            }
        }
        val found = ArrayList<LineStack>(count)
        val walk = LookupPass(reads, queries, parsed, (start - (from?.base ?: 0L)).toInt(), count, from) { found += it }
        while (!walk.finished) walk.step()?.let { return Result.Error(it) }
        return Result.Ok(Held(start, found, !walk.truncated, start))
    }

    private suspend fun holdMore() {
        val near = lock.withLock { held.takeUnless { distrust } } ?: return
        if (near.start > 0 && near.shown - near.start <= HELD) {
            val first = maxOf(0, near.start - HELD)
            val before = read(first, near.start - first).getOrElse { return }
            join(before.takeIf { it.end == near.start } ?: return, near)
        }
        if (!near.ended && near.end - near.shown <= HELD) {
            join(near, read(near.end, HELD).getOrElse { return })
        }
    }

    private suspend fun join(newer: Held, older: Held) = lock.withLock {
        val now = held ?: return@withLock
        if (now.start != older.start && now.end != newer.end) return@withLock
        val rows = if (now.start == older.start) newer.rows + now.rows else now.rows + older.rows
        val start = if (now.start == older.start) newer.start else now.start
        val ended = if (now.start == older.start) now.ended else older.ended
        val from = (now.shown - start - MAX_HELD / 2).coerceIn(0, maxOf(0, rows.size - MAX_HELD))
        val kept = rows.drop(from).take(MAX_HELD)
        held = Held(start + from, kept, ended && from + kept.size == rows.size, now.shown)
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
        held = null
        counted.cancel()
        stacks = -1
        check = LookupCheck(reads, reads.actorFacts(), queries, parsed, CHECK_PAGES.toLong() * PAGE)
        counted = count(check)
    }

    private fun readAhead() {
        if (holding?.isActive != true) holding = scope.launch { holdMore() }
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
        private const val CHECK_PAGES = 1
        private const val NEAR_STACKS = 10
        private const val HELD = 50
        private const val MAX_HELD = 500
        private const val AHEAD_RECORDS = 20_000L
        private val LATE_WAIT = 1.seconds
        private val EXPORT_WAIT = 30.seconds
        private val IDLE = 5.minutes
        private val IDLE_CHECK = 30.seconds

        const val PAGE: Int = 5
    }
}
