package com.tracel.platform.common.lookup

import com.tracel.api.history.ActorFacts
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.result.Result
import com.tracel.platform.common.command.flag.ParsedLookupArgs

/**
 * The checkpoint right before stack [start]: where a walk that makes lines
 * has to begin to show it, found by keys alone from the nearest checkpoint
 * the count left, [from].
 */
internal class LookupAim(
    private val reads: HistoryReads,
    private val facts: ActorFacts,
    private val queries: List<HistoryQuery>,
    private val parsed: ParsedLookupArgs,
    private val from: Checkpoint?,
    private val start: Long,
) {
    private val base = from?.base ?: 0L

    /**
     * The checkpoint, or `null` when [from] is as close as it gets.
     */
    suspend fun find(): Result<Checkpoint?, HistoryReadError> {
        if (start <= base) return Result.Ok(null)
        val units = when (val got = rowsBefore()) {
            is Result.Error -> return got
            is Result.Ok -> got.value ?: return Result.Ok(null)
        }
        if (units == 0L) return Result.Ok(null)
        return snapshotAt(units)
    }

    private suspend fun rowsBefore(): Result<Long?, HistoryReadError> {
        var opens = -1L
        val stacker = stacker { emitted, firstPending -> if (opens < 0 && base + emitted == start) opens = firstPending }
        val keys = LookupKeys(reads, facts, queries, parsed, from?.cursors.orEmpty())
        val line = LookupKeys.Line()
        var starts = LongArray(BATCH)
        var units = 0
        var pos = 0L
        while (opens < 0) {
            val out = LookupKeys.Keys(BATCH)
            val more = when (val got = keys.next(BATCH, out)) {
                is Result.Error -> return got
                is Result.Ok -> got.value
            }
            if (units + out.units > starts.size) starts = starts.copyOf(maxOf(starts.size * 2, units + out.units))
            for (k in 0 until out.units) starts[units + k] = pos + out.starts[k]
            units += out.units
            for (i in 0 until out.size) stacker.add(out.at(i, line), pos++)
            if (!more || out.units == 0) stacker.finish() else stacker.settle(out.last)
            if (opens < 0 && !more) return Result.Ok(null)
        }
        var low = 0
        var high = units
        while (low < high) {
            val mid = (low + high) ushr 1
            if (starts[mid] <= opens) low = mid + 1 else high = mid
        }
        return Result.Ok(maxOf(0, low - 1).toLong())
    }

    private suspend fun snapshotAt(units: Long): Result<Checkpoint?, HistoryReadError> {
        val stacker = stacker { _, _ -> }
        val keys = LookupKeys(reads, facts, queries, parsed, from?.cursors.orEmpty())
        val line = LookupKeys.Line()
        var pos = 0L
        var left = units
        var frontier = Long.MAX_VALUE
        while (left > 0) {
            val out = LookupKeys.Keys(BATCH)
            val ask = minOf(left, BATCH.toLong()).toInt()
            when (val got = keys.next(ask, out)) {
                is Result.Error -> return got
                is Result.Ok -> if (out.units < ask) return Result.Ok(null)
            }
            for (i in 0 until out.size) stacker.add(out.at(i, line), pos++)
            frontier = out.last
            stacker.settle(frontier)
            left -= out.units
        }
        return Result.Ok(Checkpoint(start, keys.cursors(), stacker.snapshot(frontier)))
    }

    private fun stacker(onEvery: (Long, Long) -> Unit) = LookupStacker<Unit>(
        each = parsed.each,
        make = {},
        absorb = { _, _ -> },
        emit = {},
        every = 1,
        onEvery = onEvery,
    ).also { stacker -> from?.let { stacker.seed(it.ghosts) } }

    companion {
        private const val BATCH = 1024
    }
}
