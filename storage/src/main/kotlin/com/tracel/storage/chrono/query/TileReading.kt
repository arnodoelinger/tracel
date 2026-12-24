package com.tracel.storage.chrono.query

import com.tracel.engine.log.TileReader
import com.tracel.engine.log.TileReaders
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.storage.chrono.Changes
import com.tracel.storage.chrono.ChronoKinds
import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.LookupPlan
import com.tracel.storage.chrono.RowVisitor
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.hash.IntIndex
import com.tracel.storage.util.eachTask

private val slots = ThreadLocal.withInitial { Slots() }

/**
 * Has [readers] go over the blocks of every tile [plans] pick something in, many tiles at once.
 */
internal fun <T : Any> ChronoReader.tiles(
    plans: List<LookupPlan>,
    whole: Boolean,
    changes: Changes,
    readers: TileReaders<T>,
): List<T> {
    val since = plans.minOfOrNull { it.since } ?: return emptyList()
    val everything by lazy { gather.byTile(Lane.BLOCKS, since) }
    val found = HashMap<Long, History>()
    for (plan in plans) {
        for (tile in if (plan.anywhere) everything.keys.filter(plan::admits) else plan.tiles(this)) {
            val pieces = found[tile.packed]?.pieces
                ?: if (plan.anywhere) everything.getValue(tile) else gather.tile(tile, Lane.BLOCKS, since)
            if (pieces.any { plan.reaches(it.capsule) }) found.getOrPut(tile.packed) { History(tile, pieces) }.plans += plan
        }
    }

    val tiles = found.values.sortedWith(compareBy({ it.tile.world }, { it.tile.x }, { it.tile.z }))
    val out = arrayOfNulls<Any>(tiles.size)
    eachTask(tiles.size) { t ->
        out[t] = TileReading(
            history = tiles[t],
            since = since,
            whole = whole,
            changes = changes,
            slots = slots.get(),
            readers = readers,
        ).read()
    }
    @Suppress("UNCHECKED_CAST")
    return out.filterNotNull() as List<T>
}

private class History(val tile: Tile, val pieces: List<Piece>) {
    val plans = ArrayList<LookupPlan>(1)
}

private class TileReading<T : Any>(
    private val history: History,
    private val since: Long,
    private val whole: Boolean,
    private val changes: Changes,
    private val slots: Slots,
    readers: TileReaders<T>,
) : RowVisitor {
    private val tile = history.tile
    private val plans = history.plans
    private val shapes = ArrayList<BlockShape>()
    private val withExtras = HashMap<BlockShape, Int>(0)
    private val reader = readers.open(synchronized(changes) { changes.world(tile) }, tile.x, tile.z, shapes)
    private var anyPicked = false

    fun read(): T? {
        slots.ids.clear()
        val pieces = history.pieces.filter { piece -> whole || plans.any { it.reaches(piece.capsule) } }
        val apart = (1 until pieces.size).all { pieces[it - 1].lastSeq < pieces[it].firstSeq }
        if (apart) for (piece in pieces) piece.capsule.eachRow(this)
        else Rows.concat(pieces.map { it.rows() }).sorted().each(this)
        val read = reader.done()
        return if (anyPicked) read else null
    }

    override fun row(
        seq: Long, millis: Long, cell: Int, actor: Int, kind: Int,
        before: Int, after: Int, beforeExtras: ByteArray?, afterExtras: ByteArray?,
    ) {
        if (millis < since) return
        var picked = false
        for (p in plans.indices) {
            if (plans[p].picks(
                    tile = tile,
                    millis = millis,
                    cell = cell,
                    actor = actor,
                    kind = kind,
                    before = before,
                    after = after,
                    beforeExtras = beforeExtras,
                    afterExtras = afterExtras,
                )
            ) picked = true
        }
        val cause = ChronoKinds.cause(kind)
        if (!picked && (!whole || cause.isBookkeeping)) return
        anyPicked = anyPicked || picked

        var marks = if (picked) TileReader.PICKED else 0
        if (actor == 0 && cause.isNatural) marks = marks or TileReader.BY_WORLD
        if (ChronoKinds.action(kind) == ActionKind.BLOCK_CLICK) marks = marks or TileReader.CLICK
        reader.row(
            seq = seq,
            cell = cell,
            before = slotOf(before, beforeExtras),
            after = slotOf(after, afterExtras),
            marks = marks,
        )
    }

    private fun slotOf(id: Int, extras: ByteArray?): Int {
        if (extras != null && extras.isNotEmpty()) {
            val shape = synchronized(changes) { changes.shape(id, extras) }
            return withExtras.getOrPut(shape) { shapes.size.also { shapes += shape } }
        }
        val known = slots.ids.size
        val at = slots.ids.add(id)
        if (at == known) {
            if (at == slots.of.size) slots.of = slots.of.copyOf(at * 2)
            slots.of[at] = shapes.size
            shapes += synchronized(changes) { changes.shape(id, null) }
        }
        return slots.of[at]
    }
}

private class Slots {
    val ids = IntIndex(64)
    var of = IntArray(64)
}
