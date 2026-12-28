package com.tracel.storage.format.migrations

import com.tracel.engine.model.actor.VisitTimeline
import com.tracel.engine.model.flow.FlowLot
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.world.BlockPos
import com.tracel.storage.Interning
import com.tracel.storage.StorageUnit
import com.tracel.storage.chrono.*
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.bits.ByteWriter
import com.tracel.storage.codec.*
import com.tracel.storage.ffm.Bytes.i32
import com.tracel.storage.ffm.Bytes.i64
import com.tracel.storage.ffm.Bytes.i8
import com.tracel.storage.lsm.LsmOptions
import com.tracel.storage.spi.EngineCursor
import com.tracel.storage.spi.KeyValueEngine
import com.tracel.storage.spi.MutationBatch
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.util.*
import java.util.logging.Logger

/**
 * 1.0 to 1.1.
 */
internal object WorldToCapsules {
    private val logger = Logger.getLogger(WorldToCapsules::class.java.name)

    private const val CHUNK_ROWS = 200_000
    private const val BATCH_KEYS = 4096
    private const val WINDOW_MILLIS = LsmOptions.DAY_MILLIS

    private val RECORDS = listOf(
        Tag.WCHG, Tag.EVENT, Tag.EVENT_ENTITY, Tag.TXN, Tag.TXN_LOT, Tag.CONTAINER_SLOT, Tag.ACTOR_VISIT,
        Tag.ACTOR_MODE,
    )

    private val INDEXES = listOf(
        Tag.WCHG_AT, Tag.WCHG_AT_SECTION, Tag.WCHG_ENTITY, Tag.EVENT_ACTOR, Tag.EVENT_TIME, Tag.TXN_BY_ID,
        Tag.ACTOR, Tag.ITEM, Tag.TIME, Tag.SPATIAL, Tag.INTERN_REVERSE,
    )

    internal fun convert(engine: KeyValueEngine, chunkRows: Int = CHUNK_ROWS, afterChunk: () -> Unit = {}) {
        val interning = Interning()
        StorageUnit.open(engine).use(interning::restore)
        val folding = Folding(engine, interning, chunkRows, afterChunk)

        folding.fold(Tag.WCHG) { cursor ->
            val v = cursor.value()
            record(cursor.keyU64(1), if (Wchg.kind[v] == Wchg.SECTION) Section.current(v) else v, shelf)
            out.delete(cursor.key())
        }
        events(folding)
        items(folding)
        containers(folding)
        players(folding)
        discard(engine)
        engine.sync()
        if (folding.total > 0) logger.info("Converted ${folding.total} rows of history.")
    }

    private class Shelf {
        val builders = HashMap<Triple<Long, Lane, Long>, RowsBuilder>()
        var rows = 0

        fun builder(tile: Tile, lane: Lane, window: Long): RowsBuilder =
            builders.getOrPut(Triple(tile.packed, lane, window)) { RowsBuilder(16) }
    }

    private class Chunk(val source: StorageUnit, val out: StorageUnit, val shelf: Shelf)

    private class Folding(
        val engine: KeyValueEngine,
        val interning: Interning,
        private val chunkRows: Int,
        private val afterChunk: () -> Unit,
    ) {
        var total = 0L

        fun fold(tag: Tag, take: Chunk.(EngineCursor) -> Unit) {
            var from = tag.prefix
            var more = true
            while (more) {
                StorageUnit.open(engine).use { source ->
                    StorageUnit.open(engine).use { out ->
                        val chunk = Chunk(source, out, Shelf())
                        more = false
                        source.scan(tag.prefix, from).use { cursor ->
                            while (cursor.next()) {
                                chunk.take(cursor)
                                if (chunk.shelf.rows >= chunkRows) {
                                    from = cursor.key()
                                    more = true
                                    break
                                }
                            }
                        }
                        commit(chunk)
                    }
                }
            }
        }

        private fun commit(chunk: Chunk) {
            val out = chunk.out
            for ([key, builder] in chunk.shelf.builders) {
                val [packed, lane, window] = key
                shelve(out, Tile(packed), lane, window, builder.rows().sorted())
            }
            if (out.batch.isEmpty()) return
            engine.write(out.batch, durable = true)
            total += chunk.shelf.rows
            if (chunk.shelf.rows >= chunkRows) logger.info("Converting the database: $total rows of history done.")
            afterChunk()
        }

        private fun shelve(unit: StorageUnit, tile: Tile, lane: Lane, window: Long, rows: Rows) {
            var from = 0
            while (from < rows.size) {
                var until = minOf(rows.size, from + Chrono.CAPSULE_ROWS)
                while (until < rows.size && rows.seq[until] == rows.seq[until - 1]) until++
                var part = if (from == 0 && until == rows.size) rows else rows.pick(IntArray(until - from) { from + it })
                unit.get(ChronoKeys.capsule(tile, lane, part.seq[part.size - 1]))?.let {
                    part = Rows.concat(listOf(lane.open(it).rows(), part)).sorted()
                }
                val bytes = lane.encode(part, window)
                val view = lane.open(MemorySegment.ofArray(bytes))
                ChronoKeys.filing(
                    tile, lane, view.firstSeq, view.lastSeq, view.millis()[0],
                    TrackIds.of(interning, unit, lane, view), bytes, unit::put,
                )
                from = until
            }
        }
    }

    private fun events(folding: Folding) {
        val entities = HashMap<Long, UUID>()
        StorageUnit.open(folding.engine).use { unit ->
            unit.scan(Tag.EVENT_ENTITY.prefix).use { c ->
                while (c.next()) entities[Tag.EVENT_ENTITY.long(c, 1)] = Tag.EVENT_ENTITY.uuid(c, 0)
            }
        }
        folding.fold(Tag.EVENT) { cursor ->
            val v = cursor.value()
            val seq = cursor.keyU64(1)
            val world = v.i32(5)
            val x = v.i32(9)
            val z = v.i32(17)
            val millis = v.i64(21)
            val tile = if (world == 0) Tile.of(0, 0, 0) else Tile.at(world, x, z)
            val text = if (v.byteSize() > 29) v.asSlice(29).toArray(ValueLayout.JAVA_BYTE) else null
            val uuid = entities[seq]
            shelf.builder(tile, Lane.EVENTS, Math.floorDiv(millis, WINDOW_MILLIS)).addEntity(
                seq,
                millis,
                if (world == 0) 0 else Cell.of(x, v.i32(13), z).packed,
                v.i32(1),
                v.i8(0).toInt(),
                0,
                uuid?.mostSignificantBits ?: 0L,
                uuid?.leastSignificantBits ?: 0L,
                text,
                null,
            )
            shelf.rows++
            out.delete(cursor.key())
            if (uuid != null) out.delete(Tag.EVENT_ENTITY[uuid, seq])
        }
    }

    private fun items(folding: Folding) {
        val interning = folding.interning
        folding.fold(Tag.TXN) { cursor ->
            val v = cursor.value()
            val seq = cursor.keyU64(1)
            val flows = Txn.flowCount[v]
            val world = Txn.world[v]
            val millis = Txn.epochMillis[v]
            val home = if (world == 0) Tile.of(0, 0, 0) else Tile.at(world, Txn.x[v], Txn.z[v])
            fun tileOf(id: Int): Long? = if (id == 0) null else tileOfHolder(interning, source, out, id)?.packed
            val filing = ItemRows.filing(
                home.packed, flows, tileOf(Txn.causedBy[v]),
                { tileOf(Txn.source[v, it]) }, { tileOf(Txn.destination[v, it]) },
            )

            val lots = ArrayList<FlowLot>()
            source.scan(Tag.TXN_LOT[seq]).use { c ->
                while (c.next()) {
                    lots += FlowLot(
                        Tag.TXN_LOT.int(c, 1),
                        LotId(Tag.TXN_LOT.long(c, 2)),
                        Quantity(Scalar.asLong(c.value())),
                    )
                    out.delete(c.key())
                }
            }

            val blobs = ItemRows.lotsByFlow(lots, flows)
            val cell = if (world == 0) 0 else Cell.of(Txn.x[v], Txn.y[v], Txn.z[v]).packed
            val window = Math.floorDiv(millis, WINDOW_MILLIS)
            for ([tile, indexes] in filing) {
                val b = shelf.builder(Tile(tile), Lane.ITEMS, window)
                for (i in indexes) {
                    b.addFlow(
                        seq,
                        millis,
                        cell,
                        Txn.causedBy[v],
                        ItemRows.kindOf(Txn.cause[v], Txn.kind[v, i]),
                        Txn.item[v, i],
                        Txn.source[v, i],
                        Txn.destination[v, i],
                        i,
                        Txn.quantity[v, i],
                        Txn.id[v],
                        blobs[i],
                        home,
                    )
                    shelf.rows++
                }
            }
            out.delete(cursor.key())
        }
    }

    private fun containers(folding: Folding) {
        val interning = folding.interning
        folding.fold(Tag.CONTAINER_SLOT) { cursor ->
            val v = cursor.value()
            val holderId = Tag.CONTAINER_SLOT.int(cursor, 0)
            val seq = Tag.CONTAINER_SLOT.long(cursor, 1)
            val millis = ContainerSlot.epochMillis[v]
            val count = ContainerSlot.count[v]
            val sink = ByteWriter(8 + count * 8)
            sink.varint(count.toLong())
            for (i in 0 until count) {
                sink.varint(ContainerSlot.slot[v, i].toLong())
                sink.varint(ContainerSlot.itemKeyId[v, i].toLong())
                sink.varint(ContainerSlot.quantity[v, i])
            }
            val tile = tileOfHolder(interning, source, out, holderId) ?: Tile.of(0, 0, 0)
            shelf.builder(tile, Lane.CONTAINERS, Math.floorDiv(millis, WINDOW_MILLIS))
                .addEntity(seq, millis, 0, holderId, 0, 0, 0L, 0L, sink.toByteArray(), null)
            shelf.rows++
            out.delete(cursor.key())
        }
    }

    private fun tileOfHolder(interning: Interning, source: StorageUnit, out: StorageUnit, id: Int): Tile? {
        (val world, val x, val z) = when (val holder = runCatching { interning.resolveHolder(source, id) }.getOrNull()) {
            is HolderId.Block -> BlockPos(holder.world, holder.x, holder.y, holder.z)
            is HolderId.PlacedBlock -> BlockPos(holder.world, holder.x, holder.y, holder.z)
            else -> return null
        }
        return Tile.at(interning.internWorld(out, world), x, z)
    }

    private fun players(folding: Folding) {
        val global = Tile.of(0, 0, 0)
        var n = 0L
        fun seqOf(millis: Long) = (millis shl 12) or (n++ and 4095)
        folding.fold(Tag.ACTOR_VISIT) { c ->
            val holder = Tag.ACTOR_VISIT.int(c, 0)
            val start = Tag.ACTOR_VISIT.long(c, 1)
            val end = Scalar.asLong(c.value())
            fun add(millis: Long, kind: Int) {
                shelf.builder(global, Lane.VISITS, Math.floorDiv(millis, WINDOW_MILLIS))
                    .addEntity(seqOf(millis), millis, 0, holder, kind, 0, 0L, 0L, null, null)
                shelf.rows++
            }
            add(start, 0)
            if (end != VisitTimeline.OPEN) add(end, 1)
            out.delete(c.key())
        }
        folding.fold(Tag.ACTOR_MODE) { c ->
            val millis = Tag.ACTOR_MODE.long(c, 1)
            shelf.builder(global, Lane.MODES, Math.floorDiv(millis, WINDOW_MILLIS)).addEntity(
                seqOf(millis), millis, 0, Tag.ACTOR_MODE.int(c, 0), 0, Scalar.asInt(c.value()), 0L, 0L, null, null,
            )
            shelf.rows++
            out.delete(c.key())
        }
    }

    private fun record(seq: Long, v: MemorySegment, into: Shelf) {
        val world = Wchg.world[v]
        val x = Wchg.x[v]
        val y = Wchg.y[v]
        val z = Wchg.z[v]
        val millis = Wchg.epochMillis[v]
        val actor = Wchg.causedBy[v]
        val kind = ChronoKinds.of(Wchg.cause[v], Wchg.action[v])
        val window = Math.floorDiv(millis, WINDOW_MILLIS)
        when (Wchg.kind[v]) {
            Wchg.BLOCK -> {
                into.builder(Tile.at(world, x, z), Lane.BLOCKS, window).add(
                    seq, millis, Cell.of(x, y, z).packed, actor, kind, BlockChange.before[v], BlockChange.after[v],
                    blob(BlockChange.beforeExtras.slice(v)), blob(BlockChange.afterExtras.slice(v)),
                )
                into.rows++
            }

            Wchg.SECTION -> {
                val b = into.builder(Tile.at(world, x, z), Lane.BLOCKS, window)
                val base = Section.baseSeq(v)
                val extras = Section.extrasAll(v)
                Section.forEachPosition(v) { index, packed ->
                    val e = extras?.get(index)
                    b.add(
                        base + index, millis,
                        Cell.of(
                            x + Section.positionX(packed),
                            y + Section.positionY(packed),
                            z + Section.positionZ(packed)
                        ).packed,
                        actor, kind, Section.before(v, index), Section.after(v, index), e?.before, e?.after,
                    )
                    into.rows++
                }
            }

            Wchg.ENTITY -> {
                val uuid = EntityChange.entity[v]
                into.builder(Tile.at(world, x, z), Lane.ENTITIES, window).addEntity(
                    seq, millis, Cell.of(x, y, z).packed, actor, kind, EntityChange.type[v],
                    uuid.mostSignificantBits, uuid.leastSignificantBits,
                    blob(EntityChange.beforeExtras.slice(v)), blob(EntityChange.afterExtras.slice(v)),
                )
                into.rows++
            }

            else -> error("World change $seq is of a kind this Tracel does not know.")
        }
    }

    private fun blob(slice: MemorySegment): ByteArray? =
        if (slice.byteSize() == 0L) null else slice.toArray(ValueLayout.JAVA_BYTE)

    private fun discard(engine: KeyValueEngine) {
        val old = BooleanArray(256)
        for (tag in RECORDS + INDEXES) old[tag.byte.toInt() and 0xFF] = true
        engine.flush()
        do {
            var removed = 0L
            for (category in History.BLOCKS..History.EVENTS) for (segment in engine.history(category)) {
                removed += engine.rewriteSegment(segment.id) { key, value ->
                    value == null || !old[key[0].toInt() and 0xFF]
                }.rowsRemoved
            }
        } while (removed > 0)
        for (tag in RECORDS + INDEXES) deleteAll(engine, tag)
    }

    private fun deleteAll(engine: KeyValueEngine, tag: Tag) {
        StorageUnit.open(engine).use { unit ->
            var batch = MutationBatch()
            unit.scan(tag.prefix).use { cursor ->
                while (cursor.next()) {
                    batch.delete(cursor.key())
                    if (batch.size >= BATCH_KEYS) {
                        engine.write(batch, durable = false)
                        batch = MutationBatch()
                    }
                }
            }
            engine.write(batch, durable = true)
        }
    }
}
