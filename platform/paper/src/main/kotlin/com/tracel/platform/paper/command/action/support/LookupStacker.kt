package com.tracel.platform.paper.command.action.support

import com.tracel.platform.paper.command.presenter.line.Stackable
import com.tracel.platform.paper.util.units.MILLIS_PER_MINUTE

/**
 * Folds lines, newest first, into stacks and hands each over once it can no longer change and nothing yet to come
 * sorts before it: the order the pages show, without ever holding the whole search.
 *
 * What a stack is made of is [S]: the page's stack, or nothing at all when only the count matters.
 */
internal class LookupStacker<S>(
    private val each: Boolean,
    private val make: (Stackable) -> S,
    private val absorb: (S, Stackable) -> Unit,
    private val emit: (S) -> Unit,
    private val every: Long = 0,
    private val onEvery: (emitted: Long, firstPending: Long) -> Unit = { _, _ -> },
) {
    private val byKey = HashMap<Any, Open<S>>()
    private val halves = HashMap<Pair<Any, Long>, Open<S>>()
    private val visitNewest = HashMap<Long, Long>()
    private val pending = ArrayList<Open<S>>()
    private var made = 0L
    private var emitted = 0L

    val handed: Long get() = emitted
    val firstPending: Long get() = pending.minOfOrNull { it.pos } ?: Long.MAX_VALUE

    private class Open<S>(
        val stack: S?,
        val key: Any,
        val first: Long,
        val visit: Long?,
        val counted: Boolean,
        val seq: Long,
        val pos: Long,
    ) {
        var oldest = first
        var group = first
        var waiting = false
    }

    /**
     * Takes [line], the one at position [pos] of the stream.
     */
    fun add(line: Stackable, pos: Long) {
        if (each) {
            val waiting = if (line.pairs) halves.remove(line.key to line.millis) else null
            waiting?.waiting = false
            if (waiting != null && waiting.counted != line.counted) {
                take(waiting, line)
                return
            }
            val own = open(line, pos)
            if (line.pairs) {
                own.waiting = true
                halves[line.key to line.millis] = own
            }
            return
        }
        val existing = byKey[line.key]
        if (existing != null && (line.visit != null || existing.oldest - line.millis <= GAP_MILLIS)) {
            take(existing, line)
            return
        }
        val own = open(line, pos)
        line.visit?.let { visit -> own.group = visitNewest.getOrPut(visit) { line.millis } }
        byKey[line.key] = own
    }

    /**
     * Whether [line] would only join a stack already open: then it adds a count, and nothing to show.
     */
    fun absorbs(line: Stackable): Boolean {
        if (each) return false
        val existing = byKey[line.key] ?: return false
        return line.visit != null || existing.oldest - line.millis <= GAP_MILLIS
    }

    /**
     * No line still to come is newer than [frontier].
     */
    fun settle(frontier: Long) {
        if (pending.isEmpty()) return
        pending.sortWith(ORDER)
        val oldest = if (every > 0) suffixOldest() else null
        var n = 0
        while (n < pending.size && (closed(pending[n], frontier) || pending.size - n > MAX_PENDING)) {
            release(pending[n++])
            if (oldest != null && emitted % every == 0L) onEvery(emitted, oldest[n])
        }
        if (n > 0) pending.subList(0, n).clear()
    }

    /**
     * Nothing more comes.
     */
    fun finish() = settle(Long.MIN_VALUE)

    /**
     * What is open now, with lines to come no newer than [frontier].
     */
    fun snapshot(frontier: Long): StackGhosts {
        fun ghost(open: Open<S>) = StackGhosts.Ghost(open.key, open.oldest, open.first, open.visit, open.counted, open.group)
        return StackGhosts(
            made,
            byKey.values.filter { !closed(it, frontier) }.map(::ghost),
            halves.values.filter { !closed(it, frontier) }.map(::ghost),
            visitNewest.filter { it.key <= frontier },
        )
    }

    /**
     * Starts from [ghosts]: the stacks they open take lines, and are never handed over.
     */
    fun seed(ghosts: StackGhosts) {
        made = ghosts.made
        for (g in ghosts.cells) byKey[g.key] = ghost(g)
        for (g in ghosts.halves) halves[g.key to g.first] = ghost(g).also { it.waiting = true }
        visitNewest += ghosts.visits
    }

    private fun suffixOldest(): LongArray {
        val oldest = LongArray(pending.size + 1)
        oldest[pending.size] = Long.MAX_VALUE
        for (i in pending.size - 1 downTo 0) oldest[i] = minOf(oldest[i + 1], pending[i].pos)
        return oldest
    }

    private fun ghost(g: StackGhosts.Ghost): Open<S> = Open<S>(null, g.key, g.first, g.visit, g.counted, -1, -1).also {
        it.oldest = g.oldest
        it.group = g.group
    }

    private fun take(open: Open<S>, line: Stackable) {
        open.oldest = minOf(open.oldest, line.millis)
        open.stack?.let { absorb(it, line) }
    }

    private fun open(line: Stackable, pos: Long): Open<S> =
        Open(make(line), line.key, line.millis, line.visit, line.counted, made++, pos).also { pending += it }

    // Visits and repeats take whatever fits until the stream has passed them;
    // halves, until the next millisecond.
    private fun closed(open: Open<S>, frontier: Long): Boolean {
        val below = when {
            each -> if (open.waiting) open.first else Long.MAX_VALUE
            open.visit != null -> open.visit
            else -> open.oldest - GAP_MILLIS
        }
        return frontier < below
    }

    @Suppress("UNCHECKED_CAST")
    private fun release(open: Open<S>) {
        if (byKey[open.key] === open) byKey.remove(open.key)
        if (open.waiting) halves.remove(open.key to open.first)
        open.visit?.let { visitNewest.remove(it) }
        emitted++
        emit(open.stack as S)
    }

    companion {
        private const val GAP_MILLIS = MILLIS_PER_MINUTE
        private const val MAX_PENDING = 10_000

        private val ORDER = compareByDescending<Open<*>> { it.group }
            .thenBy { it.visit ?: Long.MIN_VALUE }
            .thenBy { if (it.visit != null) it.oldest else 0L }
            .thenBy { it.seq }
    }
}
