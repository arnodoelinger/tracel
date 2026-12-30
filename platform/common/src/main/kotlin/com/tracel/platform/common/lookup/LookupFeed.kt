package com.tracel.platform.common.lookup

import com.tracel.api.history.*
import com.tracel.api.result.Result

/**
 * The records of some histories merged newest first, each read a chunk at a time
 * and only when it is asked for.
 *
 * Holds one chunk per history.
 */
internal class LookupFeed(
    histories: List<History>,
    private val facts: ActorFacts,
    from: List<HistoryCursor?> = emptyList(),
    private val first: Int = FIRST_CHUNK,
    private val last: Int = LAST_CHUNK,
) {
    private val started = HistoryCursor(System.currentTimeMillis(), Long.MAX_VALUE)
    private val lanes = histories.mapIndexed { n, history -> Lane(history, from.getOrNull(n)).also { it.next = it.last; it.chunk = first } }

    private class Lane(val history: History, var last: HistoryCursor?) {
        val buffer = ArrayDeque<HistoryRecord>()
        var next: HistoryCursor? = null
        var done = false
        var chunk = 0
    }

    /**
     * Where each history has been read to; a feed made from them carries on from there.
     */
    fun cursors(): List<HistoryCursor?> = lanes.map { it.last }

    /**
     * The next record, or the flows of one transaction together;
     * `null` at the end.
     */
    suspend fun next(): Result<List<HistoryRecord>?, HistoryReadError> {
        for (lane in lanes) {
            while (lane.buffer.isEmpty() && !lane.done) refill(lane)?.let { return Result.Error(it) }
        }
        var lane: Lane? = null
        for (candidate in lanes) {
            val head = candidate.buffer.firstOrNull() ?: continue
            if (lane == null || head.cursor > lane.buffer.first().cursor) lane = candidate
        }
        if (lane == null) return Result.Ok(null)
        val first = lane.buffer.removeFirst()
        lane.last = first.cursor
        if (first !is ItemFlow) return Result.Ok(listOf(first))
        val flows = arrayListOf<HistoryRecord>(first)
        while (lane.buffer.firstOrNull().let { it is ItemFlow && it.cursor == first.cursor }) {
            flows += lane.buffer.removeFirst()
        }
        return Result.Ok(flows)
    }

    /**
     * After the end: asks again below the last record, for what was written
     * down there meanwhile.
     */
    fun reopen() {
        for (lane in lanes) {
            lane.done = false
            lane.next = lane.last ?: started
        }
    }

    private suspend fun refill(lane: Lane): HistoryReadError? {
        (val records, val next) = when (val got = lane.history.page(lane.next, lane.chunk)) {
            is Result.Ok -> got.value
            is Result.Error -> return got.error
        }
        facts.learn(records)
        lane.buffer += records
        lane.next = next
        lane.done = next == null
        lane.chunk = minOf(lane.chunk * 2, last)
        return null
    }

    companion {
        private const val FIRST_CHUNK = 256
        private const val LAST_CHUNK = 65_536
    }
}
