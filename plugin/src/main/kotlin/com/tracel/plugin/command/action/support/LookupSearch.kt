package com.tracel.plugin.command.action.support

import com.tracel.api.history.BlockRecord
import com.tracel.api.history.CauseKind
import com.tracel.api.history.EntityRecord
import com.tracel.api.history.EventRecord
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.ItemFlow
import com.tracel.api.result.Res
import com.tracel.plugin.command.args.lookup.ParsedLookupArgs
import com.tracel.plugin.command.presenter.LookupPresenter
import com.tracel.plugin.command.presenter.line.ChangeLinePresenter
import com.tracel.plugin.command.presenter.line.LineStack
import com.tracel.plugin.command.presenter.line.LoggedLine
import com.tracel.plugin.util.units.MILLIS_PER_MINUTE
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One lookup, read as the pages ask for it. */
internal class LookupSearch(
    private val reads: HistoryReads,
    private val queries: List<HistoryQuery>,
    val parsed: ParsedLookupArgs,
    val flushed: Boolean,
    private var late: Deferred<Unit>? = null,
) {
    /** What the sender sees of the page asked for. */
    class View(val page: Int, val rows: List<LineStack>, val total: Int)

    private val lock = Mutex()
    private val stacks = ArrayList<LineStack>()
    private val byKey = HashMap<Any, LineStack>()
    private val halves = HashMap<Pair<Any, Long>, LineStack>()
    private val visitNewest = HashMap<Long, Long>()
    private val facts = reads.actorFacts()
    private var sorted: List<LineStack>? = null
    private var read = false
    private var shown = false

    /** Page [asked], with the whole search read first. */
    suspend fun page(asked: Int): Res<View, HistoryReadError> = lock.withLock {
        drain()?.let { return@withLock Res.Err(it) }
        // The first page shows what there is at once; only a later turn to the end waits for the look
        catchUp { shown && asked >= maxOf(1, pagesOf(stacks.size)) }?.let { return@withLock Res.Err(it) }
        shown = true
        val total = maxOf(1, pagesOf(stacks.size))
        val page = if (asked > total) 1 else asked
        val all = ordered()
        Res.Ok(View(page, all.subList(minOf(all.size, (page - 1) * PAGE), minOf(all.size, page * PAGE)), total))
    }

    /** Every line of the search, in the order the pages show them. */
    suspend fun all(): Res<List<LineStack>, HistoryReadError> = lock.withLock {
        drain()?.let { return@withLock Res.Err(it) }
        catchUp(EXPORT_WAIT) { true }?.let { return@withLock Res.Err(it) }
        Res.Ok(ordered())
    }

    /**
     * Folds in what the world turned out to have before Tracel, once that look is done. Those lines always sort last,
     * so the pages already shown stay as they were; only the end of the search may have to wait, and not for long.
     */
    private suspend fun catchUp(wait: Duration = LATE_WAIT, needed: () -> Boolean): HistoryReadError? {
        val pending = late ?: return null
        if (!pending.isCompleted && needed()) withTimeoutOrNull(wait) { pending.join() }
        if (!pending.isCompleted) return null
        late = null
        stacks.clear()
        byKey.clear()
        halves.clear()
        visitNewest.clear()
        sorted = null
        read = false
        return drain()
    }

    private fun ordered(): List<LineStack> = sorted ?: stacks.sortedWith(
        compareByDescending<LineStack> { it.group }.thenComparator { a, b ->
            if (a.first.visit != null && a.first.visit == b.first.visit) a.oldest.compareTo(b.oldest) else 0
        },
    ).also { sorted = it }

    private fun pagesOf(rows: Int) = (rows + PAGE - 1) / PAGE

    private suspend fun drain(): HistoryReadError? {
        if (read) return null
        val found = ArrayList<HistoryRecord>()
        for (query in queries) {
            when (val got = reads.history(query).page(null, Int.MAX_VALUE)) {
                is Res.Ok -> found += got.value.records
                is Res.Err -> return got.error
            }
        }
        found.sortByDescending { it.cursor }
        facts.learn(found)

        val starts = IntArray(found.size + 1)
        var units = 0
        var at = 0
        while (at < found.size) {
            starts[units++] = at
            val record = found[at++]
            if (record is ItemFlow) while (at < found.size && found[at].let { it is ItemFlow && it.cursor == record.cursor }) at++
        }
        starts[units] = found.size

        val lines = arrayOfNulls<Any>(units)
        val chunks = (units + CHUNK - 1) / CHUNK
        if (chunks <= 1) {
            for (u in 0 until units) lines[u] = linesOf(found, starts[u], starts[u + 1])
        } else {
            withContext(Dispatchers.Default) {
                (0 until chunks).map { c ->
                    async {
                        for (u in c * CHUNK until minOf(units, (c + 1) * CHUNK)) lines[u] = linesOf(found, starts[u], starts[u + 1])
                    }
                }.awaitAll()
            }
        }
        for (made in lines) {
            when (made) {
                is LoggedLine -> stack(made)
                is List<*> -> for (line in made) stack(line as LoggedLine)
            }
        }
        read = true
        return null
    }

    private fun linesOf(found: List<HistoryRecord>, from: Int, to: Int): Any? = when (val record = found[from]) {
        is BlockRecord -> if (hidden(record)) null else ChangeLinePresenter.logged(record, facts)
        is EntityRecord -> if (ChangeLinePresenter.isKeptOnly(record)) null else ChangeLinePresenter.logged(record, facts)
        is EventRecord -> ChangeLinePresenter.logged(record, facts)
        is ItemFlow -> ChangeLinePresenter.logged(found.subList(from, to).map { it as ItemFlow }, parsed.item, parsed.natural, facts)
    }

    // An unseen change is the one thing worth showing even when it has no name
    private fun hidden(record: BlockRecord): Boolean =
        parsed.actions.isEmpty() && !parsed.natural && !parsed.turnings && record.cause != CauseKind.UNSEEN &&
            record.cause != CauseKind.PREDATES &&
            ChangeLinePresenter.isUnnamedChange(record)

    private fun stack(line: LoggedLine) {
        if (parsed.each) {
            val waiting = if (line.pairs) halves.remove(line.key to line.millis) else null
            if (waiting != null && waiting.first.counted != line.counted) {
                waiting.add(line)
                return
            }
            val own = LineStack(line)
            if (line.pairs) halves[line.key to line.millis] = own
            stacks += own
            return
        }
        val existing = byKey[line.key]
        if (existing != null && (line.visit != null || existing.oldest - line.millis <= GAP_MILLIS)) existing.add(line)
        else LineStack(line).also {
            line.visit?.let { visit -> it.group = visitNewest.getOrPut(visit) { line.millis } }
            byKey[line.key] = it
            stacks += it
        }
    }

    companion {
        const val PAGE: Int = LookupPresenter.LOOKUP_PAGE

        private const val GAP_MILLIS = MILLIS_PER_MINUTE
        private val LATE_WAIT = 2.seconds
        private val EXPORT_WAIT = 30.seconds
        private const val CHUNK = 4096
    }
}
