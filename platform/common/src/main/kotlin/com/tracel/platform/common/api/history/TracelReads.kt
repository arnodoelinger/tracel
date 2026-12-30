package com.tracel.platform.common.api.history

import com.tracel.api.actor.Actor
import com.tracel.api.history.*
import com.tracel.api.item.GameItem
import com.tracel.api.item.ItemHolder
import com.tracel.api.item.ItemKind
import com.tracel.api.result.Result
import com.tracel.api.result.TracelException
import com.tracel.api.result.andThen
import com.tracel.api.result.getOrElse
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.engine.ledger.ItemForms
import com.tracel.platform.common.api.ApiConversions
import com.tracel.platform.common.api.addon.Extensions
import com.tracel.platform.common.capture.CaptureBacklog
import com.tracel.platform.common.server.game
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import com.tracel.engine.store.ActorFacts as StoredActors

private val PAGE_AHEAD = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

private const val WATCH_EVERY_MILLIS = 1_000L
private const val WATCH_LATE_MILLIS = 5_000L
private const val AHEAD_FROM = 4096

/**
 * [HistoryReads] over the world, transaction and event logs.
 */
public class TracelReads(
    private val itemForms: ItemForms,
    private val actors: StoredActors,
    private val captures: CaptureBacklog,
    private val rows: HistoryRows,
    private val open: () -> Boolean = { true },
) : HistoryReads {
    private inner class LogHistory(override val query: HistoryQuery) : History {
        private val walking = Walking()
        private var ahead: Ahead? = null

        override val records: Flow<HistoryRecord>
            get() = flow {
                var from: HistoryCursor? = null
                var size = History.DEFAULT_PAGE
                do {
                    (val records1 = records, val next) = page(from, size).getOrElse { throw TracelException(it) }
                    for (record in records1) emit(record)
                    from = next
                    size = grown(size)
                } while (from != null)
            }

        private inner class Ahead(val from: HistoryCursor, val size: Int) {
            val page = PAGE_AHEAD.async { made(from, size) }
        }

        override suspend fun page(from: HistoryCursor?, size: Int): Result<HistoryPage, HistoryReadError> {
            val waiting = ahead
            ahead = null
            val page = if (waiting != null && waiting.from == from && waiting.size <= size) {
                waiting.page.await()
            } else {
                made(from, size)
            }
            val next = (page as? Result.Ok)?.value?.next
            if (next != null && size >= AHEAD_FROM) ahead = Ahead(next, size)
            return page
        }

        override fun scan(from: HistoryCursor?): HistoryScan = LogScan(
            rows = rows,
            query = query,
            start = from,
            learn = ::learnItemNames,
        )

        private suspend fun made(from: HistoryCursor?, size: Int): Result<HistoryPage, HistoryReadError> {
            val page = rows.page(query, from, size, walking).getOrElse { return Result.Error(it) }
            learnItemNames(page.rows)
            val items = page.filter.materials
            val records = page.rows.flatMap { ApiConversions.records(it, query, items, page.rolled) }
            return Result.Ok(HistoryPage(records, page.next))
        }
    }

    override fun read(query: HistoryQuery): History = LogHistory(query)

    override fun actorFacts(): ActorFacts = Actors(actors)

    override suspend fun lastTouched(place: BlockPlace): Result<Actor, HistoryReadError> {
        val changes = read(LookupArea.of(place)) { what { only(RecordKind.BLOCK); exceptNatural() } }
        return first(changes) { it.actor != null }
            .andThen { found -> found?.actor?.let { Result.Ok(it) } ?: Result.Error(HistoryReadError.NotFound) }
    }

    override fun kindOf(item: GameItem): ItemKind = ApiConversions.item(game.keyOf(item))

    override suspend fun origin(kind: ItemKind): Result<ItemFlow, HistoryReadError> {
        val moves = read(LookupArea.Server) { what { only(RecordKind.ITEM); item(kind); exceptNatural() } }
        return first(moves) { it is ItemFlow && it.from is ItemHolder.Appeared }
            .andThen { found -> (found as? ItemFlow)?.let { Result.Ok(it) } ?: Result.Error(HistoryReadError.NotFound) }
    }

    override suspend fun whoTook(
        chest: BlockPlace,
        kind: ItemKind,
        last: Duration?,
        build: ReadSpec.() -> Unit,
    ): Result<List<ContainerTaker>, HistoryReadError> {
        val holder = ItemHolder.Container(chest)
        val history = read(
            where = LookupArea.of(chest),
            last = last,
            what = RecordFilter(
                kinds = setOf(RecordKind.ITEM),
                item = kind,
                exactItem = kind.variant != null,
                natural = false,
            ),
            build = build,
        )
        val took = LinkedHashMap<Actor?, ContainerTaker>()
        for (flow in history.page(null, Int.MAX_VALUE).getOrElse { return Result.Error(it) }.records) {
            if (flow !is ItemFlow || flow.from != holder || flow.to == holder) continue
            val was = took[flow.actor]
            val amount = (was?.amount ?: 0L) + flow.amount
            took[flow.actor] = ContainerTaker(flow.actor, amount, maxOf(was?.last ?: flow.at, flow.at))
        }
        return Result.Ok(took.values.sortedByDescending { it.amount })
    }

    override suspend fun settle(): Boolean = captures.flush()

    override fun watch(query: HistoryQuery): Flow<HistoryRecord> {
        val from = maxOf(System.currentTimeMillis(), query.since?.toEpochMilli() ?: 0L)
        return flow {
            val seen = HashSet<HistoryRecord>()
            while (open()) {
                delay(WATCH_EVERY_MILLIS.milliseconds)
                val since = maxOf(from, System.currentTimeMillis() - WATCH_LATE_MILLIS)
                val recent = read(query.copy(since = Instant.ofEpochMilli(since))).page(null, Int.MAX_VALUE)
                    .getOrElse { throw TracelException(it) }.records
                for (record in recent.asReversed()) if (seen.add(record)) emit(record)
                seen.removeAll { it.at.toEpochMilli() < since }
                query.until?.let { if (since > it.toEpochMilli()) return@flow }
            }
        }
    }

    private suspend fun first(
        history: History,
        wanted: (HistoryRecord) -> Boolean,
    ): Result<HistoryRecord?, HistoryReadError> {
        var from: HistoryCursor? = null
        var size = History.DEFAULT_PAGE
        do {
            (val records, val next) = history.page(from, size).getOrElse { return Result.Error(it) }
            records.firstOrNull(wanted)?.let { return Result.Ok(it) }
            from = next
            size = grown(size)
        } while (from != null)
        return Result.Ok(null)
    }

    private suspend fun learnItemNames(rows: List<Row>) {
        val keys = rows.filterIsInstance<Row.Txn>().flatMapTo(HashSet()) { row -> row.transaction.flows.map { it.itemKey } }
        if (keys.isNotEmpty()) Extensions.live.names.learn(keys) { itemForms.get(it) }
    }
}

private fun grown(size: Int): Int = if (size >= Int.MAX_VALUE / 4) Int.MAX_VALUE else size * 4
