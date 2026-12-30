package com.tracel.platform.common.lookup

import com.tracel.api.history.ActorFacts
import com.tracel.api.history.HistoryCursor
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.result.Result
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescue
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.monitoring.Telemetry
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/**
 * The one walk down the whole lookup that counts its stacks and leaves a [Checkpoint] every [every]
 * of them, in [points]. It reads keys, not records: see [LookupKeys].
 *
 * A thread to key and one to stack; the world log reads ahead on its own.
 */
internal class LookupCheck(
    reads: HistoryReads,
    facts: ActorFacts,
    queries: List<HistoryQuery>,
    parsed: ParsedLookupArgs,
    every: Long,
    private val reader: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val stacker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    private val keys = LookupKeys(reads, facts, queries, parsed)
    private val trail = CheckpointTrail(parsed.each, every)

    val points: List<Checkpoint> get() = trail.points

    private class Batch(val cursors: List<HistoryCursor?>, val keys: LookupKeys.Keys, val ended: Boolean)

    /**
     * Walks to the end of history.
     */
    suspend fun run(): Result<Long, HistoryReadError> = rescue({ failure ->
        Telemetry.error(failure)
        Result.Error(HistoryReadError.Failed(failure.messageOrName()))
    }) { walk() }

    private suspend fun walk(): Result<Long, HistoryReadError> = coroutineScope {
        val batches = Channel<Batch>(AHEAD)
        val reading = async(reader) {
            try {
                var ended = false
                while (!ended) {
                    val cursors = keys.cursors()
                    val out = LookupKeys.Keys(BATCH)
                    ended = when (val got = keys.next(BATCH, out)) {
                        is Result.Error -> return@async got.error
                        is Result.Ok -> !got.value
                    }
                    batches.send(Batch(cursors, out, ended))
                }
                null
            } finally {
                batches.close()
            }
        }
        withContext(stacker) {
            val line = LookupKeys.Line()
            for (batch in batches) {
                trail.begin(batch.cursors)
                val got = batch.keys
                for (i in 0 until got.size) trail.add(got.at(i, line))
                trail.settle(if (batch.ended || got.last == Long.MIN_VALUE) null else got.last)
            }
        }
        reading.await()?.let { Result.Error(it) } ?: Result.Ok(trail.handed)
    }

    companion {
        private const val BATCH = 8192
        private const val AHEAD = 2
    }
}
