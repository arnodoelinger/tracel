package com.tracel.platform.paper.features.lookup

import com.tracel.api.history.*
import com.tracel.api.result.Res
import com.tracel.api.result.getOrElse
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.paper.features.lookup.line.LineKey
import com.tracel.platform.paper.features.lookup.line.Stackable

/**
 * The stack keys of a lookup.
 */
internal class LookupKeys(
    private val reads: HistoryReads,
    private val facts: ActorFacts,
    private val queries: List<HistoryQuery>,
    parsed: ParsedLookupArgs,
    from: List<HistoryCursor?> = emptyList(),
) {
    private val lines = LookupLines(parsed, facts)
    private val lanes = queries.mapIndexed { n, query -> Lane(query, from.getOrNull(n)) }

    /**
     * What a batch of keys is.
     */
    class Keys(capacity: Int) {
        var size = 0; private set
        var millis = LongArray(capacity); private set
        var keys = arrayOfNulls<Any>(capacity); private set
        var visits = LongArray(capacity); private set
        var flags = ByteArray(capacity); private set
        var last = Long.MIN_VALUE
        var units = 0; private set
        var starts = IntArray(capacity); private set

        fun begin() {
            if (units == starts.size) starts = starts.copyOf(units * 2)
            starts[units++] = size
        }

        fun add(millis: Long, key: Any, visit: Long?, counted: Boolean, pairs: Boolean) {
            if (size == this.millis.size) grow()
            this.millis[size] = millis
            keys[size] = key
            visits[size] = visit ?: 0
            flags[size] = ((if (visit != null) VISIT else 0) or (if (counted) COUNTED else 0) or (if (pairs) PAIRS else 0)).toByte()
            size++
        }

        /**
         * Key [i], in [line]: one line read again and again, for whoever copies what it keeps.
         */
        fun at(i: Int, line: Line): Line {
            line.millis = millis[i]
            line.key = keys[i]!!
            val f = flags[i].toInt()
            line.visit = if (f and VISIT != 0) visits[i] else null
            line.counted = f and COUNTED != 0
            line.pairs = f and PAIRS != 0
            return line
        }

        private fun grow() {
            val cap = millis.size * 2
            millis = millis.copyOf(cap)
            keys = keys.copyOf(cap)
            visits = visits.copyOf(cap)
            flags = flags.copyOf(cap)
        }
    }

    /**
     * A [Stackable] for the stacker to read, and forget.
     */
    class Line : Stackable {
        override var millis = 0L
        override var key: Any = Unit
        override var visit: Long? = null
        override var counted = false
        override var pairs = false
    }

    private inner class Lane(query: HistoryQuery, start: HistoryCursor?) {
        private val skim = reads.read(query).skim(start)
        private var page: SkimPage? = null
        private var known: Array<List<LineKey>?> = emptyArray()
        private var i = 0
        private var headMillis = 0L
        private var headSeq = 0L

        var ended = false; private set
        var any = start != null; private set
        var lastMillis = start?.millis ?: 0L; private set
        var lastSeq = start?.seq ?: 0L; private set

        fun newer(other: Lane): Boolean =
            headMillis > other.headMillis || (headMillis == other.headMillis && headSeq > other.headSeq)

        /**
         * Finds the head, reading on when the page ran out; an error if that failed.
         */
        suspend fun ready(): HistoryReadError? {
            if (ended) return null
            var page = page
            if (page == null || i >= page.size) {
                page = skim.next().getOrElse { return it }
                this.page = page
                if (page == null) {
                    ended = true
                    return null
                }
                // Only the lines of items ask who is who
                val flows = page.samples.filter { it.first() is ItemFlow }.flatten()
                if (flows.isNotEmpty()) facts.learn(flows)
                known = arrayOfNulls(page.samples.size)
                i = 0
            }
            headMillis = page.millis(i)
            headSeq = page.seq(i)
            return null
        }

        fun take(out: Keys) {
            val page = page!!
            val sample = page.sample(i++)
            val keys = known[sample] ?: lines.keys(page.samples[sample]).also { known[sample] = it }
            out.begin()
            for (key in keys) out.add(headMillis, key.key, key.visit, key.counted, key.pairs)
            any = true
            lastMillis = headMillis
            lastSeq = headSeq
            out.last = headMillis
        }
    }

    /**
     * Where each query has been read to, as a feed of its histories would say it.
     */
    fun cursors(): List<HistoryCursor?> = lanes.map { if (it.any) HistoryCursor(it.lastMillis, it.lastSeq) else null }

    /**
     * Keys of at least [units] more rows into [out]; `false` once the walk is over.
     */
    suspend fun next(units: Int, out: Keys): Res<Boolean, HistoryReadError> {
        var taken = 0
        while (taken < units) {
            var best: Lane? = null
            for (lane in lanes) {
                lane.ready()?.let { return Res.Err(it) }
                if (lane.ended) continue
                if (best == null || lane.newer(best)) best = lane
            }
            best ?: return Res.Ok(false)
            best.take(out)
            taken++
        }
        return Res.Ok(true)
    }

    companion {
        private const val VISIT = 1
        private const val COUNTED = 2
        private const val PAIRS = 4
    }
}
