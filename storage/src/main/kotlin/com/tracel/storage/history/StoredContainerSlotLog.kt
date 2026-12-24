package com.tracel.storage.history

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.store.ContainerSlotLog
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.StoredCounters
import com.tracel.storage.chrono.Chrono
import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.bits.ByteWriter
import com.tracel.storage.chrono.bits.SegmentReader
import com.tracel.storage.chrono.query.Sieve
import java.lang.foreign.MemorySegment

/**
 * Where a container's contents sat, slot by slot, over time.
 */
class StoredContainerSlotLog(
    storage: TracelStorage,
    private val counters: StoredCounters,
    chrono: Chrono = Chrono.of(storage),
) : AbstractChronoLog(storage, chrono), ContainerSlotLog {
    override suspend fun record(holder: HolderId, epochMillis: Long, slots: Map<Int, Pair<ItemKey, Long>>) {
        val seq = counters.nextSeq().raw
        storage.write {
            val interning = storage.interning
            val holderId = interning.internHolder(this, holder)
            val sink = ByteWriter(8 + slots.size * 8)
            sink.varint(slots.size.toLong())
            for ([slot, stack] in slots) {
                val [itemKey, quantity] = stack
                sink.varint(slot.toLong())
                sink.varint(interning.internItemKey(this, itemKey).toLong())
                sink.varint(quantity)
            }
            val tile = tileOf(this, holder)
            chrono.writer(this, Lane.CONTAINERS)
                .addEntity(tile, seq, epochMillis, 0, holderId, 0, 0, 0L, 0L, sink.toByteArray(), null)
        }
    }

    override suspend fun layoutAt(holder: HolderId, asOfMillis: Long, limit: Int): Map<Int, Pair<ItemKey, Long>>? {
        if (limit <= 0) return null
        return storage.read {
            val holderId = storage.interning.findHolderId(this, holder) ?: return@read null
            val reader = chrono.reader(this)
            val found = reader.select(listOf(tileOf(this, holder)), Sieve.ALL, Lane.CONTAINERS)
            val newest = ArrayList<Pair<Rows, Int>>()
            for (f in found) for (r in 0 until f.rows.size) if (f.rows.actor[r] == holderId) newest += f.rows to r
            newest.sortByDescending { [rows, r] -> rows.seq[r] }
            for ([rows, r] in newest.take(limit)) if (rows.millis[r] <= asOfMillis) return@read decode(
                this,
                rows.beforeExtrasAt(r)
            )
            null
        }
    }

    private fun decode(unit: StorageUnit, blob: ByteArray?): Map<Int, Pair<ItemKey, Long>> {
        if (blob == null) return emptyMap()
        val c = SegmentReader(MemorySegment.ofArray(blob))
        return buildMap {
            repeat(c.varintInt()) { put(c.varintInt(), storage.interning.resolveItemKey(unit, c.varintInt()) to c.varint()) }
        }
    }

    private fun tileOf(unit: StorageUnit, holder: HolderId): Tile {
        (val world, val x, val z) = when (holder) {
            is HolderId.Block -> BlockPos(holder.world, holder.x, holder.y, holder.z)
            is HolderId.PlacedBlock -> BlockPos(holder.world, holder.x, holder.y, holder.z)
            else -> return Tile.of(0, 0, 0)
        }
        return Tile.at(storage.interning.internWorld(unit, world), x, z)
    }
}
