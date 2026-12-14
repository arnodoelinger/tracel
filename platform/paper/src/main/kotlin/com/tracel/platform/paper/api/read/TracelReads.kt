package com.tracel.platform.paper.api.read

import com.tracel.api.actor.Actor
import com.tracel.api.history.ActorFacts
import com.tracel.api.history.ContainerTaker
import com.tracel.api.history.History
import com.tracel.api.history.HistoryCursor
import com.tracel.api.history.HistoryPage
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.ItemFlow
import com.tracel.api.history.RecordKind
import com.tracel.api.item.ItemHolder
import com.tracel.api.item.ItemKind
import com.tracel.api.result.Res
import com.tracel.api.result.TracelException
import com.tracel.api.result.andThen
import com.tracel.api.result.getOrElse
import com.tracel.api.world.LookupArea
import com.tracel.api.world.place
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.api.addon.Extensions
import com.tracel.platform.paper.services.TracelServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

private val PAGE_AHEAD = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

private const val WATCH_EVERY_MILLIS = 1_000L
private const val WATCH_LATE_MILLIS = 5_000L
private const val AHEAD_FROM = 4096

/**
 * [HistoryReads] over the world, transaction and event logs.
 */
internal class TracelReads(
    private val services: TracelServices,
    private val rows: HistoryRows = HistoryRows(services),
    private val open: () -> Boolean = { true },
) : HistoryReads {
    override fun history(query: HistoryQuery): History = read(query)

    override fun actorFacts(): ActorFacts = Actors(services.storage.actors)

    override fun Block.history(build: HistoryQuery.Builder.() -> Unit): History =
        read(HistoryQuery(area = LookupArea.of(place)).with(build))

    override suspend fun Block.lastTouchedBy(): Res<Actor, HistoryReadError> =
        first(read(HistoryQuery(area = LookupArea.of(place), kinds = setOf(RecordKind.BLOCK)))) { it.actor != null }
            .andThen { found -> found?.actor?.let { Res.Ok(it) } ?: Res.Err(HistoryReadError.NotFound) }

    override fun Player.history(build: HistoryQuery.Builder.() -> Unit): History =
        read(HistoryQuery(by = setOf(Actor.Player(uniqueId))).with(build))

    override fun LookupArea.history(build: HistoryQuery.Builder.() -> Unit): History =
        read(HistoryQuery(area = this).with(build))

    override fun ItemStack.kind(): ItemKind = ApiConversions.item(toItemKey())

    override suspend fun ItemStack.origin(): Res<ItemFlow, HistoryReadError> =
        first(trail()) { it is ItemFlow && it.from is ItemHolder.Appeared }
            .andThen { found -> (found as? ItemFlow)?.let { Res.Ok(it) } ?: Res.Err(HistoryReadError.NotFound) }

    override fun ItemStack.trail(build: HistoryQuery.Builder.() -> Unit): History =
        read(HistoryQuery(kinds = setOf(RecordKind.ITEM), item = kind(), exactItem = true).with(build))

    override suspend fun Block.whoTook(
        kind: ItemKind,
        build: HistoryQuery.Builder.() -> Unit,
    ): Res<List<ContainerTaker>, HistoryReadError> {
        val chest = ItemHolder.Container(place)
        val history = read(
            HistoryQuery(
                area = LookupArea.of(chest.place),
                kinds = setOf(RecordKind.ITEM),
                item = kind,
                exactItem = kind.variant != null,
            ).with(build),
        )
        val took = LinkedHashMap<Actor?, ContainerTaker>()
        for (flow in history.page(null, Int.MAX_VALUE).getOrElse { return Res.Err(it) }.records) {
            if (flow !is ItemFlow || flow.from != chest || flow.to == chest) continue
            val was = took[flow.actor]
            val amount = (was?.amount ?: 0L) + flow.amount
            took[flow.actor] = ContainerTaker(flow.actor, amount, maxOf(was?.last ?: flow.at, flow.at))
        }
        return Res.Ok(took.values.sortedByDescending { it.amount })
    }

    override suspend fun settle(): Boolean = services.capturing.flushCapture()

    override fun watch(build: HistoryQuery.Builder.() -> Unit): Flow<HistoryRecord> {
        val query = HistoryQuery().with(build)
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
    ): Res<HistoryRecord?, HistoryReadError> {
        var from: HistoryCursor? = null
        var size = History.DEFAULT_PAGE
        do {
            (val records, val next) = history.page(from, size).getOrElse { return Res.Err(it) }
            records.firstOrNull(wanted)?.let { return Res.Ok(it) }
            from = next
            size = grown(size)
        } while (from != null)
        return Res.Ok(null)
    }

    private fun read(query: HistoryQuery): History = LogHistory(query)

    private suspend fun learnItemNames(rows: List<Row>) {
        val keys = rows.filterIsInstance<Row.Txn>().flatMapTo(HashSet()) { row -> row.transaction.flows.map { it.itemKey } }
        if (keys.isNotEmpty()) Extensions.live.learnItemNames(keys) { services.storage.itemForms.get(it) }
    }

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

        override suspend fun page(from: HistoryCursor?, size: Int): Res<HistoryPage, HistoryReadError> {
            val waiting = ahead
            ahead = null
            val page = if (waiting != null && waiting.from == from && waiting.size <= size) {
                waiting.page.await()
            } else {
                made(from, size)
            }
            val next = (page as? Res.Ok)?.value?.next
            if (next != null && size >= AHEAD_FROM) ahead = Ahead(next, size)
            return page
        }

        private suspend fun made(from: HistoryCursor?, size: Int): Res<HistoryPage, HistoryReadError> {
            val page = rows.page(query, from, size, walking).getOrElse { return Res.Err(it) }
            learnItemNames(page.rows)
            val item = query.item?.let { page.filter.material }
            val records = page.rows.flatMap { row ->
                when (row) {
                    is Row.World -> listOfNotNull(ApiConversions.record(row.change, query, page.rolled))
                    is Row.Txn -> ApiConversions.records(row.transaction, query, item, page.rolled)
                    is Row.Event -> listOf(ApiConversions.record(row.event))
                }
            }
            return Res.Ok(HistoryPage(records, page.next))
        }
    }
}

private fun grown(size: Int): Int = if (size >= Int.MAX_VALUE / 4) Int.MAX_VALUE else size * 4
