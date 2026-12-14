package com.tracel.platform.paper.command.action.support

import com.tracel.api.history.ActorFacts
import com.tracel.api.history.HistoryCursor
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.result.Res
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.common.failure.rescue
import com.tracel.platform.paper.api.read.LeanReads
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.services.monitoring.Telemetry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * The one walk down the whole lookup that counts its stacks and leaves a [Checkpoint] every [every]
 * of them, in [points]. It reads keys, not records: see [LookupKeys].
 *
 * A thread to key and one to stack; the world log reads ahead on its own.
 */
internal class LookupCheck(
    rows: LeanReads,
    facts: ActorFacts,
    queries: List<HistoryQuery>,
    parsed: ParsedLookupArgs,
    every: Long,
    private val reader: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val stacker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    private val keys = LookupKeys(rows, facts, queries, parsed)
    private val trail = CheckpointTrail(parsed.each, every)

    val points: List<Checkpoint> get() = trail.points

    private class Batch(val cursors: List<HistoryCursor?>, val keys: LookupKeys.Keys, val ended: Boolean)

    /**
     * Walks to the end of history.
     */
    suspend fun run(): Res<Long, HistoryReadError> = rescue({ failure ->
        Telemetry.error(failure)
        Res.Err(HistoryReadError.Failed(failure.messageOrName()))
    }) { walk() }

    private suspend fun walk(): Res<Long, HistoryReadError> = coroutineScope {
        val batches = Channel<Batch>(AHEAD)
        val reading = async(reader) {
            try {
                var ended = false
                while (!ended) {
                    val cursors = keys.cursors()
                    val out = LookupKeys.Keys(BATCH)
                    ended = when (val got = keys.next(BATCH, out)) {
                        is Res.Err -> return@async got.error
                        is Res.Ok -> !got.value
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
        reading.await()?.let { Res.Err(it) } ?: Res.Ok(trail.handed)
    }

    companion {
        private const val BATCH = 8192
        private const val AHEAD = 2
    }
}
