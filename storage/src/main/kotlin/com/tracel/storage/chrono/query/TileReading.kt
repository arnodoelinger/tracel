package com.tracel.storage.chrono.query

import com.tracel.engine.log.TileRows
import com.tracel.model.world.ActionKind
import com.tracel.model.world.block.BlockShape
import com.tracel.storage.chrono.Changes
import com.tracel.storage.chrono.ChronoKinds
import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.LookupPlan
import com.tracel.storage.chrono.RowVisitor
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.hash.IntIndex
import com.tracel.storage.util.eachTask

private val rooms = ThreadLocal.withInitial { Room() }

private const val KEPT_ROWS = 1 shl 18

/**
 * Has [read] go over the blocks of every tile [plans] pick something in, many tiles at once.
 */
internal fun <T : Any> ChronoReader.tiles(
    plans: List<LookupPlan>,
    whole: Boolean,
    changes: Changes,
    read: (TileRows) -> T,
): List<T> {
    val since = plans.minOfOrNull { it.since } ?: return emptyList()
    val found = HashMap<Long, History>()
    for (plan in plans) for (tile in plan.tiles(this)) {
        val pieces = found[tile.packed]?.pieces ?: gather.tile(tile, Lane.BLOCKS, since)
        if (pieces.any { plan.reaches(it.capsule) }) found.getOrPut(tile.packed) { History(tile, pieces) }.plans += plan
    }

    val tiles = found.values.sortedWith(compareBy({ it.tile.world }, { it.tile.x }, { it.tile.z }))
    val out = arrayOfNulls<Any>(tiles.size)
    eachTask(tiles.size) { t ->
        val room = rooms.get()
        val rows = TileReading(
            history = tiles[t],
            since = since,
            whole = whole,
            changes = changes,
            room = room,
        ).rows()
        if (rows != null) out[t] = read(rows)
        // One tile of redstone must not stay with the thread forever
        if (room.seqs.size > KEPT_ROWS) rooms.remove()
    }
    @Suppress("UNCHECKED_CAST")
    return out.filterNotNull() as List<T>
}

private class History(val tile: Tile, val pieces: List<Piece>) {
    val plans = ArrayList<LookupPlan>(1)
}

private class TileReading(
    private val history: History,
    private val since: Long,
    private val whole: Boolean,
    private val changes: Changes,
    private val room: Room,
) : RowVisitor {
    private val tile = history.tile
    private val plans = history.plans
    private val shapes = ArrayList<BlockShape>()
    private val withExtras = HashMap<BlockShape, Int>(0)
    private var size = 0
    private var anyPicked = false

    fun rows(): TileRows? {
        room.ids.clear()
        val pieces = history.pieces.filter { piece -> whole || plans.any { it.reaches(piece.capsule) } }
        val apart = (1 until pieces.size).all { pieces[it - 1].lastSeq < pieces[it].firstSeq }
        if (apart) for (piece in pieces) piece.capsule.eachRow(this)
        else Rows.concat(pieces.map { it.rows() }).sorted().each(this)
        if (!anyPicked) return null
        return TileRows(
            world = synchronized(changes) { changes.world(tile) },
            tileX = tile.x,
            tileZ = tile.z,
            size = size,
            seqs = room.seqs,
            cells = room.cells,
            befores = room.befores,
            afters = room.afters,
            marks = room.marks,
            shapes = shapes,
        )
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

        var mark = if (picked) TileRows.PICKED else 0
        if (actor == 0 && cause.isNatural) mark = mark or TileRows.BY_WORLD
        if (ChronoKinds.action(kind) == ActionKind.BLOCK_CLICK) mark = mark or TileRows.CLICK
        if (size == room.seqs.size) room.grow()
        room.seqs[size] = seq
        room.cells[size] = cell
        room.befores[size] = slotOf(before, beforeExtras)
        room.afters[size] = slotOf(after, afterExtras)
        room.marks[size] = mark.toByte()
        size++
    }

    private fun slotOf(id: Int, extras: ByteArray?): Int {
        if (extras != null && extras.isNotEmpty()) {
            val shape = synchronized(changes) { changes.shape(id, extras) }
            return withExtras.getOrPut(shape) { shapes.size.also { shapes += shape } }
        }
        val known = room.ids.size
        val at = room.ids.add(id)
        if (at == known) {
            if (at == room.slots.size) room.slots = room.slots.copyOf(at * 2)
            room.slots[at] = shapes.size
            shapes += synchronized(changes) { changes.shape(id, null) }
        }
        return room.slots[at]
    }
}

private class Room {
    val ids = IntIndex(64)
    var slots = IntArray(64)
    var seqs = LongArray(4096)
    var cells = IntArray(4096)
    var befores = IntArray(4096)
    var afters = IntArray(4096)
    var marks = ByteArray(4096)

    fun grow() {
        val size = seqs.size * 2
        seqs = seqs.copyOf(size)
        cells = cells.copyOf(size)
        befores = befores.copyOf(size)
        afters = afters.copyOf(size)
        marks = marks.copyOf(size)
    }
}
