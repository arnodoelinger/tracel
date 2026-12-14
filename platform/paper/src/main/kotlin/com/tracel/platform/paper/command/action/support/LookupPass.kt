package com.tracel.platform.paper.command.action.support

import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.ItemFlow
import com.tracel.api.result.Res
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.command.presenter.line.LineStack
import com.tracel.platform.paper.command.presenter.line.LoggedLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One walk down a lookup.
 */
internal class LookupPass(
    reads: HistoryReads,
    queries: List<HistoryQuery>,
    parsed: ParsedLookupArgs,
    private val skip: Int,
    private val take: Int,
    from: Checkpoint? = null,
    private val emit: (LineStack) -> Unit,
) {
    private val facts = reads.actorFacts()
    private val lines = LookupLines(parsed, facts)
    private val feed = LookupFeed(queries.map(reads::history), facts, from?.cursors.orEmpty())
    private var seen = 0L
    private var pos = 0L
    private val stacker = LookupStacker<LineStack>(
        each = parsed.each,
        make = { LineStack(it as LoggedLine) },
        absorb = { stack, line -> stack.add(line) },
        emit = {
            if (seen >= skip && seen < skip.toLong() + take) emit(it)
            seen++
        },
    ).also { stacker -> from?.let { stacker.seed(it.ghosts) } }

    private var batch = FIRST_BATCH

    var finished = false; private set
    var records = 0L; private set
    val truncated: Boolean get() = finished && seen > skip.toLong() + take
    val stacked: Long get() = seen

    /**
     * Reads and stacks the next batch.
     */
    suspend fun step(): HistoryReadError? {
        if (finished) return null
        val units = ArrayList<List<HistoryRecord>>(batch)
        var ended = false
        while (units.size < batch) {
            when (val got = feed.next()) {
                is Res.Err -> return got.error
                is Res.Ok -> {
                    val unit = got.value
                    if (unit == null) {
                        ended = true
                        break
                    }
                    units += unit
                }
            }
        }
        records += units.sumOf { it.size }
        withContext(Dispatchers.Default) {
            for (unit in units) {
                if (unit.first() !is ItemFlow) {
                    val keys = lines.keys(unit)
                    if (keys.all(stacker::absorbs)) {
                        for (key in keys) stacker.add(key, pos++)
                        continue
                    }
                }
                for (line in lines.lines(unit)) stacker.add(line, pos++)
            }
            if (ended || units.isEmpty()) stacker.finish() else stacker.settle(units.last().first().at.toEpochMilli())
        }
        finished = ended || seen > skip.toLong() + take
        batch = minOf(batch * 2, LAST_BATCH)
        return null
    }

    /**
     * After the end: looks again below the last record.
     */
    fun reopen() {
        if (truncated) return
        feed.reopen()
        finished = false
    }

    companion {
        private const val FIRST_BATCH = 128
        private const val LAST_BATCH = 1024
    }
}
