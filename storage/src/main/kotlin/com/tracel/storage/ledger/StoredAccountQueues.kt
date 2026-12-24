package com.tracel.storage.ledger

import com.tracel.engine.ledger.repository.AccountQueues
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.AccountLot
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.transaction.TxnId
import com.tracel.storage.Interning
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.StoredCounters
import com.tracel.storage.codec.*
import com.tracel.storage.util.eachRow
import it.unimi.dsi.fastutil.longs.LongArrayList

/**
 * Each holder's queue per item key, oldest lot first, and the consuming of it:
 * a take splits the last lot it needs into the part it takes and the part that
 * keeps its place in the queue.
 */
internal class StoredAccountQueues(
    private val storage: TracelStorage,
    private val counters: StoredCounters,
    private val cache: LotCache,
    private val edges: StoredLotEdges,
    private val packs: LotPacks,
) : AccountQueues {
    private val interning: Interning get() = storage.interning

    override suspend fun accountQueue(holder: HolderId, itemKey: ItemKey): List<AccountLot> = storage.read {
        val holderId = interning.findHolderId(this, holder) ?: return@read emptyList()
        val itemKeyId = interning.findItemKeyId(this, itemKey) ?: return@read emptyList()
        val out = ArrayList<AccountLot>()
        packs.queue(this, holderId, itemKeyId).use { cursor ->
            while (cursor.next()) {
                val pack = packs.decode(holderId, itemKeyId, cursor.value())
                for (i in 0 until pack.size) out += cache.accountLot(this, holder, pack, i)
            }
        }
        out
    }

    override suspend fun takeFifo(
        holder: HolderId,
        itemKey: ItemKey,
        quantity: Quantity,
        txn: TxnId,
    ): List<LotPortion> = storage.write {
        val want = quantity.raw
        val holderId = interning.findHolderId(this, holder)
        val itemKeyId = interning.findItemKeyId(this, itemKey)
        check(holderId != null && itemKeyId != null) {
            "Insufficient balance at $holder for $itemKey: needed $want, have 0."
        }

        val queue = ArrayList<LotPack>()
        var have = 0L
        packs.queue(this, holderId, itemKeyId).use { cursor ->
            while (have < want && cursor.next()) {
                val pack = packs.decode(holderId, itemKeyId, cursor.value())
                queue += pack
                have += pack.sum
            }
        }
        check(have >= want) { "Insufficient balance at $holder for $itemKey: needed $want, short by ${want - have}." }

        val taken = ArrayList<LotPortion>(4)
        val touched = LongArrayList()
        var still = want
        for (pack in queue) {
            val keep = BooleanArray(pack.size) { true }
            var edited = pack
            for (i in 0 until pack.size) {
                val lot = pack.lots[i]
                val left = pack.remaining[i]
                touched.add(lot)
                if (still == 0L) break
                if (left <= still) {
                    keep[i] = false
                    delete(Tag.LOT_PACK[lot])
                    taken += LotPortion(LotId(lot), Quantity(left))
                    still -= left
                } else {
                    // Only the last lot can be split: its kept part stays in this queue slot
                    val split = split(this, itemKey, itemKeyId, lot, left, still, txn)
                    delete(Tag.LOT_PACK[lot])
                    put(Tag.LOT_PACK[split.keptLotId], Scalar.long(pack.id))
                    edited = LotPack(
                        id = pack.id,
                        holderId = holderId,
                        itemKeyId = itemKeyId,
                        lots = pack.lots.copyOf().also { it[i] = split.keptLotId },
                        remaining = pack.remaining.copyOf().also { it[i] = split.keptRemaining },
                        fifo = pack.fifo,
                    )
                    taken += split.taken
                    still = 0L
                    break
                }
            }
            packs.swap(this, pack, edited.keeping(keep), first = true)
        }
        cache.changed(this, *touched.toLongArray())
        taken
    }

    override suspend fun totalOf(holder: HolderId, itemKey: ItemKey): Long = storage.read {
        val holderId = interning.findHolderId(this, holder) ?: return@read 0L
        val itemKeyId = interning.findItemKeyId(this, itemKey) ?: return@read 0L
        get(Tag.TOTAL[holderId, itemKeyId])?.let { AccountRecord.total[it] } ?: 0L
    }

    override suspend fun totalsAt(holder: HolderId): Map<ItemKey, Quantity> = storage.read {
        val holderId = interning.findHolderId(this, holder) ?: return@read emptyMap()
        val out = LinkedHashMap<ItemKey, Quantity>()
        eachRow(Tag.TOTAL[holderId]) { cursor ->
            val total = AccountRecord.total[cursor.value()]
            if (total > 0) out[interning.resolveItemKey(this, KeyReader.u32(cursor.key(), 5))] = Quantity(total)
        }
        out
    }

    private class Split(val taken: LotPortion, val keptLotId: Long, val keptRemaining: Long)

    private fun split(
        unit: StorageUnit,
        itemKey: ItemKey,
        itemKeyId: Int,
        parentLotId: Long,
        remaining: Long,
        take: Long,
        txn: TxnId,
    ): Split {
        val takenId = counters.nextLotIdOn(unit)
        val keptId = counters.nextLotIdOn(unit)
        val takenQty = Quantity(take)
        val keptQty = Quantity(remaining - take)
        unit.put(Tag.LOT[takenId.raw], LotRecord.of(itemKeyId, takenQty.raw, txn.raw))
        unit.put(Tag.LOT[keptId.raw], LotRecord.of(itemKeyId, keptQty.raw, txn.raw))
        cache.put(unit, takenId, Lot(takenId, itemKey, takenQty, txn))
        cache.put(unit, keptId, Lot(keptId, itemKey, keptQty, txn))
        val splitTaken = EdgeRecord.of(EdgeRecord.SPLIT, takenQty.raw, 0, 0)
        val splitKept = EdgeRecord.of(EdgeRecord.SPLIT, keptQty.raw, 0, 0)
        edges.link(unit, parentLotId, takenId.raw, splitTaken)
        edges.link(unit, parentLotId, keptId.raw, splitKept)
        return Split(LotPortion(takenId, takenQty), keptId.raw, keptQty.raw)
    }
}

///**
// * Moves [holderId]'s running total of [itemKeyId] by [delta]; a total of zero is no row at all.
// */
//internal fun addToTotal(unit: StorageUnit, holderId: Int, itemKeyId: Int, delta: Long) {
//    if (delta == 0L) return
//    val key = Tag.TOTAL[holderId, itemKeyId]
//    val updated = (unit.get(key)?.let(Scalar::asLong) ?: 0L) + delta
//    if (updated == 0L) unit.delete(key) else unit.put(key, Scalar.long(updated))
//}
