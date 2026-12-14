package com.tracel.platform.paper.api.read

import com.tracel.api.history.HistoryCursor
import com.tracel.engine.log.lookup.HistoryWalk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex

/**
 * Where a reader is.
 */
internal class Walking {
    val lock = Mutex()
    var walk: RowWalk? = null
    var at: HistoryCursor? = null
}

/**
 * Several logs walked down as one history, newest first by cursor.
 *
 * Each log is one walk for the whole read: nothing is read twice,
 * however many pages it takes.
 */
internal class RowWalk(walks: List<HistoryWalk<Row>>) {
    private val lanes = walks.map(::Lane)

    private class Lane(val walk: HistoryWalk<Row>) {
        val buffer = ArrayDeque<Row>()
        var done = false
        var ahead: Deferred<List<Row>>? = null
    }

    /**
     * [size] rows, newest first, fewer only at the end.
     */
    suspend fun next(size: Int): List<Row> {
        val out = ArrayList<Row>(minOf(size, MAX_ASK))
        while (out.size < size) {
            var best: Lane? = null
            for (lane in lanes) {
                if (lane.buffer.isEmpty() && !lane.done) refill(lane, size - out.size)
                val head = lane.buffer.firstOrNull() ?: continue
                if (best == null || head.cursor > best.buffer.first().cursor) best = lane
            }
            out += (best ?: break).buffer.removeFirst()
        }
        return out
    }

    // A big read asks for the next batch as soon as it has this one:
    // the log reads while the caller works.
    private suspend fun refill(lane: Lane, want: Int) {
        val ask = want.coerceIn(MIN_ASK, MAX_ASK)
        val got = lane.ahead?.await() ?: lane.walk.next(ask)
        lane.ahead = null
        if (got.isEmpty()) {
            lane.done = true
            return
        }
        lane.buffer += got
        if (ask >= AHEAD_FROM) lane.ahead = READ_AHEAD.async { lane.walk.next(ask) }
    }

    companion {
        private const val MIN_ASK = 64
        private const val MAX_ASK = 65_536
        private const val AHEAD_FROM = 4096

        // One thread for every walk that reads ahead: the server needs the rest
        private val READ_AHEAD = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    }
}
