package com.tracel.storage.ledger

import com.tracel.engine.ledger.repository.PlacedRun
import com.tracel.engine.ledger.repository.PlacedRuns
import com.tracel.engine.ledger.repository.Placements
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.AccountLot
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.LotMove
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.world.packPair
import com.tracel.engine.model.world.pairHi
import com.tracel.engine.model.world.pairLo
import com.tracel.storage.Interning
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.StoredCounters
import com.tracel.storage.codec.KeyReader
import com.tracel.storage.codec.PackSum
import com.tracel.storage.codec.Scalar
import com.tracel.storage.codec.Tag
import com.tracel.storage.history.QueryProbe
import com.tracel.storage.history.walkWanted
import com.tracel.storage.util.eachRow
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap
import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.longs.*

/**
 * Where lots sit right now, kept as packs: each [LotPack] is a run of one holder's lots of
 * one item key, in queue order, and every move rewrites whole packs rather than lot rows.
 */
internal class StoredPlacements(
    private val storage: TracelStorage,
    private val counters: StoredCounters,
    private val cache: LotCache,
    private val packs: LotPacks,
) : Placements {
    private val interning: Interning get() = storage.interning

    override suspend fun placementOf(holder: HolderId, lotId: LotId): AccountLot? = storage.read {
        val holderId = interning.findHolderId(this, holder) ?: return@read null
        val pack = packs.of(this, lotId.raw)?.takeIf { it.holderId == holderId } ?: return@read null
        val i = pack.indexOf(lotId.raw)
        if (i < 0) null else cache.accountLot(this, holder, pack, i)
    }

    override suspend fun census(itemKey: ItemKey): Long = storage.read {
        val itemKeyId = interning.findItemKeyId(this, itemKey) ?: return@read 0L
        var total = 0L
        eachRow(Tag.PACK_ITEM[itemKeyId]) { cursor ->
            when (interning.resolveHolder(this, KeyReader.u32(cursor.key(), 5))) {
                is HolderId.Source, is HolderId.Sink -> return@eachRow
                else -> total += PackSum.sum[cursor.value()]
            }
        }
        total
    }

    override suspend fun currentHolderOf(lotId: LotId): HolderId? = storage.read {
        val pointer = get(Tag.LOT_PACK[lotId.raw]) ?: return@read null
        packs.holderIdOf(this, Scalar.asLong(pointer))?.let { interning.resolveHolder(this, it) }
    }

    override suspend fun currentHoldersOf(ids: Collection<LotId>): Map<LotId, HolderId> {
        if (ids.isEmpty()) return emptyMap()
        val unique = ids.distinct()
        val sorted = rawsOf(unique)
        return storage.read {
            val out = HashMap<LotId, HolderId>(unique.size)
            val holderOfPack = Long2ObjectOpenHashMap<HolderId>()
            QueryProbe.cursors(1)
            QueryProbe.scanned(sorted.size.toLong())
            walkWanted(Tag.LOT_PACK, sorted, 0, sorted.size) { at, cursor ->
                val packId = Scalar.asLong(cursor.value())
                var holder = holderOfPack.get(packId)
                if (holder == null) {
                    holder = packs.holderIdOf(this, packId)?.let { interning.resolveHolder(this, it) }
                    if (holder != null) holderOfPack.put(packId, holder)
                }
                if (holder != null) out[LotId(at)] = holder
            }
            out
        }
    }

    override suspend fun placedRuns(roots: Collection<LotId>): PlacedRuns {
        if (roots.isEmpty()) return PlacedRuns(emptyList(), emptyList())
        val unique = roots.distinct()
        val sorted = rawsOf(unique)
        return storage.read {
            val edged = LongOpenHashSet()
            walkWanted(Tag.EDGE_FROM, sorted, 0, sorted.size) { at, _ -> edged.add(at) }
            val byPack = Long2ObjectLinkedOpenHashMap<LongOpenHashSet>()
            walkWanted(Tag.LOT_PACK, sorted, 0, sorted.size) { at, cursor ->
                if (at !in edged) {
                    val packId = Scalar.asLong(cursor.value())
                    var chosen = byPack.get(packId)
                    if (chosen == null) {
                        chosen = LongOpenHashSet()
                        byPack.put(packId, chosen)
                    }
                    chosen.add(at)
                }
            }
            val runs = ArrayList<PlacedRun>(byPack.size)
            val taken = LongOpenHashSet()
            for (entry in byPack.long2ObjectEntrySet()) {
                val packId = entry.longKey
                val chosen = entry.value
                val pack = packs.read(this, packId) ?: continue
                val lots = LongArray(chosen.size)
                val quantities = LongArray(chosen.size)
                var n = 0
                for (i in 0 until pack.size) if (pack.lots[i] in chosen) {
                    lots[n] = pack.lots[i]
                    quantities[n] = pack.remaining[i]
                    n++
                }
                if (n == 0) continue
                runs += PlacedRun(interning.resolveHolder(this, pack.holderId), lots.copyOf(n), quantities.copyOf(n))
                for (k in 0 until n) taken.add(lots[k])
            }
            PlacedRuns(runs, unique.filter { it.raw !in taken })
        }
    }

    override suspend fun place(holder: HolderId, lotId: LotId, quantity: Quantity): AccountLot = storage.write {
        val lot = cache.read(this, lotId)
        notPlaced(this, lotId)
        val holderId = interning.internHolder(this, holder)
        val itemKeyId = interning.internItemKey(this, lot.itemKey)
        val fifo = counters.nextFifoSeqOn(this)
        packs.insert(this, holderId, itemKeyId, PackEntries().apply { add(lotId.raw, quantity.raw, fifo) })
        cache.changed(this, lotId.raw)
        AccountLot(holder, lot, quantity, Seq(fifo))
    }

    override suspend fun placeAll(holder: HolderId, portions: List<LotPortion>) {
        if (portions.isEmpty()) return
        storage.write {
            val holderId = interning.internHolder(this, holder)
            val seen = LongOpenHashSet(portions.size)
            val byItem = Int2ObjectLinkedOpenHashMap<PackEntries>()
            for ((lotId, quantity) in portions) {
                check(seen.add(lotId.raw)) { "Lot $lotId is already placed at $holder." }
                notPlaced(this, lotId)
                val itemKeyId = interning.internItemKey(this, cache.read(this, lotId).itemKey)
                var entries = byItem.get(itemKeyId)
                if (entries == null) {
                    entries = PackEntries()
                    byItem.put(itemKeyId, entries)
                }
                entries.add(lotId.raw, quantity.raw, counters.nextFifoSeqOn(this))
            }
            for (entry in byItem.int2ObjectEntrySet()) {
                packs.insert(this, holderId, entry.intKey, entry.value)
            }
            cache.changed(this, *seen.toLongArray())
        }
    }

    override suspend fun remove(holder: HolderId, lotId: LotId) {
        storage.write {
            val holderId = interning.findHolderId(this, holder) ?: return@write
            val pack = packs.of(this, lotId.raw)?.takeIf { it.holderId == holderId } ?: return@write
            val i = pack.indexOf(lotId.raw)
            if (i < 0) return@write
            packs.swap(this, pack, pack.keeping(BooleanArray(pack.size) { it != i }))
            delete(Tag.LOT_PACK[lotId.raw])
            cache.changed(this, lotId.raw)
        }
    }

    override suspend fun rehome(from: HolderId, to: HolderId, lotId: LotId): Quantity = storage.write {
        val pack = packs.of(this, lotId.raw)?.takeIf { it.holderId == interning.findHolderId(this, from) }
            ?: error("Lot $lotId is not currently placed at $from.")
        val quantity = Quantity(pack.remaining[pack.indexOf(lotId.raw)])
        val made = rehomeOn(this, listOf(LotMove(lotId, from, to, quantity)))
        check(made == 1) { "Lot $lotId is not currently placed at $from." }
        quantity
    }

    override suspend fun rehomeWhole(moves: List<LotMove>): Int =
        if (moves.isEmpty()) 0 else storage.write { rehomeOn(this, moves) }

    private fun rehomeOn(unit: StorageUnit, moves: List<LotMove>): Int {
        val leaving = Long2ObjectLinkedOpenHashMap<Leaving>()
        val made = claim(unit, moves, leaving)
        val whole = ArrayList<LotPack>()
        val arriving = Long2ObjectLinkedOpenHashMap<PackEntries>()
        val changed = LongArrayList(made)
        for (part in leaving.values) {
            val pack = part.pack
            val stays = BooleanArray(pack.size) { part.to[it] == STAYS || part.to[it] == pack.holderId }
            if (stays.all { it }) continue
            packs.swap(unit, pack, pack.keeping(stays))
            for (i in 0 until pack.size) if (!stays[i]) changed.add(pack.lots[i])

            if (pack.size >= WORTH_KEEPING && part.to.all { it == part.to[0] }) {
                whole += pack.at(part.to[0])
                continue
            }
            for (i in 0 until pack.size) if (!stays[i]) {
                val queue = packPair(part.to[i], pack.itemKeyId)
                var entries = arriving.get(queue)
                if (entries == null) {
                    entries = PackEntries()
                    arriving.put(queue, entries)
                }
                entries.add(pack, i)
            }
        }
        for (pack in whole) packs.settle(unit, pack)
        for (entry in arriving.long2ObjectEntrySet()) {
            val entries = entry.value
            entries.sort()
            packs.insert(unit, pairHi(entry.longKey), pairLo(entry.longKey), entries)
        }
        if (changed.isNotEmpty()) cache.changed(unit, *changed.toLongArray())
        return made
    }

    private fun claim(unit: StorageUnit, moves: List<LotMove>, leaving: Long2ObjectMap<Leaving>): Int {
        val packOf = Long2LongOpenHashMap(moves.size).apply { defaultReturnValue(NO_PACK) }
        val sorted = LongArray(moves.size) { moves[it].lotId.raw }.also { it.sort() }
        unit.walkWanted(Tag.LOT_PACK, sorted, 0, sorted.size) { at, cursor ->
            packOf.put(at, Scalar.asLong(cursor.value()))
        }
        for ([index, move] in moves.withIndex()) {
            (val lotId, val from, val to, val quantity) = move
            val packId = packOf.get(lotId.raw)
            if (packId == NO_PACK) return index
            var part = leaving.get(packId)
            if (part == null) {
                part = Leaving(packs.read(unit, packId) ?: return index)
                leaving.put(packId, part)
            }
            val i = part.pack.indexOf(lotId.raw)
            if (i < 0 || part.to[i] != STAYS || part.pack.remaining[i] != quantity.raw) return index
            if (part.pack.holderId != interning.findHolderId(unit, from)) return index
            part.to[i] = interning.internHolder(unit, to)
        }
        return moves.size
    }

    override suspend fun relocate(from: HolderId, to: HolderId) {
        storage.write {
            val fromId = interning.findHolderId(this, from) ?: return@write
            val toId = interning.internHolder(this, to)
            if (fromId == toId) return@write

            // Read the whole account out before touching any of it: rewriting keys under a cursor
            // that is still walking the same prefix is a good way to visit a key twice or not at all.
            val items = IntArrayList()
            eachRow(Tag.TOTAL[fromId]) { cursor -> items.add(KeyReader.u32(cursor.key(), 5)) }
            val moving = ArrayList<LotPack>()
            for (itemKeyId in items.toIntArray()) packs.queue(this, fromId, itemKeyId).use { cursor ->
                while (cursor.next()) moving += packs.decode(fromId, itemKeyId, cursor.value())
            }
            val lots = LongArrayList()
            for (pack in moving) {
                packs.move(this, pack, toId)
                for (lot in pack.lots) lots.add(lot)
            }
            if (lots.isNotEmpty()) cache.changed(this, *lots.toLongArray())
        }
    }

    override suspend fun replace(holder: HolderId, retiredLotId: LotId, newLotId: LotId, remaining: Quantity) {
        storage.write {
            val holderId = interning.findHolderId(this, holder) ?: error("No placement of $retiredLotId at $holder.")
            val pack = packs.of(this, retiredLotId.raw)?.takeIf { it.holderId == holderId }
                ?: error("No placement of $retiredLotId at $holder.")
            val i = pack.indexOf(retiredLotId.raw)
            check(i >= 0) { "No placement of $retiredLotId at $holder." }

            // The replacement keeps the retired lot's queue slot: for everyone who comes after,
            // it is still the oldest thing in this account.
            val lots = pack.lots.copyOf().also { it[i] = newLotId.raw }
            val left = pack.remaining.copyOf().also { it[i] = remaining.raw }
            packs.swap(this, pack, LotPack(pack.id, holderId, pack.itemKeyId, lots, left, pack.fifo))
            delete(Tag.LOT_PACK[retiredLotId.raw])
            put(Tag.LOT_PACK[newLotId.raw], Scalar.long(pack.id))
            cache.changed(this, retiredLotId.raw, newLotId.raw)
        }
    }

    private fun notPlaced(unit: StorageUnit, lotId: LotId) {
        val pointer = unit.get(Tag.LOT_PACK[lotId.raw]) ?: return
        val holderId = packs.holderIdOf(unit, Scalar.asLong(pointer)) ?: return
        error("Lot $lotId is already placed at ${interning.resolveHolder(unit, holderId)}.")
    }

    private class Leaving(val pack: LotPack) {
        val to = IntArray(pack.size) { STAYS }
    }

    companion {
        private const val NO_PACK = Long.MIN_VALUE
        private const val STAYS = Int.MIN_VALUE
        private const val WORTH_KEEPING = PACK_CAP / 4
    }
}
