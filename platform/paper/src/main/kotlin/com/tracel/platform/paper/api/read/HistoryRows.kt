package com.tracel.platform.paper.api.read

import com.tracel.api.history.HistoryCursor
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.HistoryReadError
import com.tracel.api.history.RecordKind
import com.tracel.api.result.Res
import com.tracel.api.result.getOrElse
import com.tracel.api.result.map
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescue
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.lookup.HistoryWalk
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.log.lookup.WorldRows
import com.tracel.engine.model.event.ActorEvent
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.world.WorldChange
import com.tracel.engine.rollback.job.RolledRecords
import com.tracel.engine.store.EventLog
import com.tracel.platform.paper.api.addon.ItemNames
import com.tracel.platform.paper.services.monitoring.Telemetry
import kotlinx.coroutines.sync.withLock

/**
 * One entry of a log, before it is a record: what the lookup lines are made of,
 * and the API's records too.
 */
internal sealed interface Row {
    val cursor: HistoryCursor
    val rollable: Long?

    class World(val change: WorldChange) : Row {
        override val cursor = ApiConversions.cursor(change.epochMillis, change.seq.raw)
        override val rollable: Long get() = change.seq.raw
    }

    class Txn(val transaction: Transaction) : Row {
        override val cursor = ApiConversions.cursor(transaction.epochMillis, transaction.seq.raw)
        override val rollable: Long get() = transaction.seq.raw
    }

    class Event(val event: ActorEvent) : Row {
        override val cursor = ApiConversions.cursor(event.epochMillis, event.seq.raw)
        override val rollable: Long? get() = null
    }
}

/**
 * What a query finds: the world as ids, for a reader that only tells rows apart,
 * and the items and events as rows. [item] is what the item flows are cut down to,
 * as the records are.
 */
internal class Lean(val world: HistoryWalk<WorldRows>?, val rest: RowWalk, val items: Set<String>, val rolledRecords: RolledRecords)

/**
 * Where a count gets its [Lean] walks.
 */
internal fun interface LeanReads {
    /**
     * What [query] finds below [from].
     */
    suspend fun lean(query: HistoryQuery, from: HistoryCursor?): Res<Lean, HistoryReadError>
}

/**
 * [rows] newest first, [next] where the page after them starts, and when a rollback took
 * each back, by sequence.
 */
internal class RowPage(
    val rows: List<Row>,
    val next: HistoryCursor?,
    val rolled: Map<Long, Long>,
    val filter: LookupFilter,
)

/**
 * The three logs read as one history, the way every [HistoryQuery] is answered:
 * the API's records are made of these rows, and so are the lines `/tracel lookup` shows.
 * One reader, so the two never disagree about what a query finds.
 */
internal class HistoryRows(
    private val log: TransactionLog,
    private val worldLog: WorldLog,
    private val events: EventLog,
    private val rolledRecords: RolledRecords,
    private val itemNames: ItemNames,
    private val materials: MaterialResolver = MaterialAliases::resolve,
) : LeanReads {
    /**
     * What [queries] find together, at least [size] rows older than [from], newest first.
     *
     * A reader that pages on keeps its [walking], so the next page goes on down the same walk.
     */
    suspend fun page(
        queries: List<HistoryQuery>,
        from: HistoryCursor?,
        size: Int,
        walking: Walking = Walking(),
    ): Res<RowPage, HistoryReadError> {
        if (size <= 0) return Res.Err(HistoryReadError.Unsupported("A page holds at least one record, not $size."))
        val filters = ArrayList<LookupFilter>(queries.size)
        for (query in queries) filters += filterOf(query).getOrElse { return Res.Err(it) }
        return rescue({ failure ->
            Telemetry.error(failure)
            walking.walk = null
            Res.Err(HistoryReadError.Failed(failure.messageOrName()))
        }) {
            walking.lock.withLock { read(queries, filters, from, size, walking) }
        }
    }

    /**
     * What [query] finds, [size] rows older than [from].
     */
    suspend fun page(
        query: HistoryQuery,
        from: HistoryCursor?,
        size: Int,
        walking: Walking = Walking(),
    ): Res<RowPage, HistoryReadError> = page(listOf(query), from, size, walking)

    /**
     * Every row [queries] find, newest first, in one walk.
     */
    suspend fun all(queries: List<HistoryQuery>): Res<List<Row>, HistoryReadError> =
        page(queries, null, Int.MAX_VALUE).map { it.rows }

    override suspend fun lean(query: HistoryQuery, from: HistoryCursor?): Res<Lean, HistoryReadError> {
        val filter = filterOf(query).getOrElse { return Res.Err(it) }
        val millis = from?.millis ?: Long.MAX_VALUE
        val seq = from?.seq ?: Long.MAX_VALUE
        val world = if (RecordKind.BLOCK in query.what.kinds || RecordKind.ENTITY in query.what.kinds) {
            worldLog.walkRows(filter, millis, seq)
        } else {
            null
        }
        val rest = RowWalk(others(query, filter, millis, seq))
        return Res.Ok(Lean(world, rest, filter.materials, rolledRecords))
    }

    private suspend fun filterOf(query: HistoryQuery): Res<LookupFilter, HistoryReadError> =
        Res.Ok(itemNames.narrow(ApiConversions.filter(query, materials).getOrElse { return Res.Err(it) }))

    private suspend fun walks(query: HistoryQuery, filter: LookupFilter, from: HistoryCursor?): List<HistoryWalk<Row>> {
        val millis = from?.millis ?: Long.MAX_VALUE
        val seq = from?.seq ?: Long.MAX_VALUE
        val walks = ArrayList<HistoryWalk<Row>>(3)
        if (RecordKind.BLOCK in query.what.kinds || RecordKind.ENTITY in query.what.kinds) {
            val walk = worldLog.walk(filter, millis, seq)
            walks += HistoryWalk { max -> walk.next(max).map(Row::World) }
        }
        walks += others(query, filter, millis, seq)
        return walks
    }

    private suspend fun read(
        queries: List<HistoryQuery>,
        filters: List<LookupFilter>,
        from: HistoryCursor?,
        size: Int,
        walking: Walking,
    ): Res<RowPage, HistoryReadError> {
        val walk = walking.walk.takeIf { it != null && walking.at == from }
            ?: RowWalk(queries.indices.flatMap { walks(queries[it], filters[it], from) })
        val rows = walk.next(size)
        val next = if (rows.size < size) null else rows.last().cursor
        walking.walk = if (next == null) null else walk
        walking.at = next
        val rolled = rolledRecords.of(rows.mapNotNull(Row::rollable))
        return Res.Ok(RowPage(rows, next, rolled, filters.firstOrNull() ?: LookupFilter()))
    }

    private suspend fun others(query: HistoryQuery, filter: LookupFilter, millis: Long, seq: Long): List<HistoryWalk<Row>> {
        val walks = ArrayList<HistoryWalk<Row>>(2)
        if (RecordKind.ITEM in query.what.kinds) {
            val walk = log.walk(filter, millis, seq)
            walks += HistoryWalk { max -> walk.next(max).map(Row::Txn) }
        }
        val kinds = ApiConversions.events(query)
        if (kinds.isNotEmpty()) {
            // An event has no cause, so the natural causes hidden by default must not hide it
            val said = filter.copy(excludedCauses = emptySet(), worldCauses = null)
            val walk = events.walk(said, kinds, millis, seq)
            walks += HistoryWalk { max -> walk.next(max).map(Row::Event) }
        }
        return walks
    }
}
