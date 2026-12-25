package com.tracel.engine.ledger.repository.memory

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.AccountLot
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId
import kotlinx.collections.immutable.*

internal data class RepositoryState(
    val lots: PersistentMap<LotId, Lot> = persistentHashMapOf(),
    val edgesByParent: PersistentMap<LotId, PersistentMap<LotId, LotEdge>> = persistentHashMapOf(),
    val edgesByChild: PersistentMap<LotId, PersistentMap<LotId, LotEdge>> = persistentHashMapOf(),
    val internedHolders: PersistentMap<HolderId, Int> = persistentHashMapOf(),
    val internedItems: PersistentMap<ItemKey, Int> = persistentHashMapOf(),
    val nextHolderNo: Int = 1,
    val nextItemNo: Int = 1,
    val queues: PersistentMap<AccountKey, PersistentList<AccountLot>> = persistentHashMapOf(),
    val byLot: PersistentMap<LotId, AccountLot> = persistentHashMapOf(),
    val holderOf: PersistentMap<LotId, HolderId> = persistentHashMapOf(),
    val remainingAt: PersistentMap<AccountKey, Long> = persistentHashMapOf(),
    val itemsAt: PersistentMap<HolderId, PersistentSet<ItemKey>> = persistentHashMapOf(),
    val holdersOf: PersistentMap<ItemKey, PersistentSet<HolderId>> = persistentHashMapOf(),
) {
    fun keyOrNull(holder: HolderId, itemKey: ItemKey): AccountKey? {
        val h = internedHolders[holder] ?: return null
        val i = internedItems[itemKey] ?: return null
        return AccountKey.pack(h, i)
    }

    fun requireKey(holder: HolderId, itemKey: ItemKey): AccountKey =
        keyOrNull(holder, itemKey) ?: error("no interned account for $holder / $itemKey")

    fun intern(holder: HolderId, itemKey: ItemKey): Pair<RepositoryState, AccountKey> {
        var s = this
        val h = internedHolders[holder] ?: run {
            val n = s.nextHolderNo
            s = s.copy(internedHolders = s.internedHolders.putting(holder, n), nextHolderNo = n + 1)
            n
        }
        val i = s.internedItems[itemKey] ?: run {
            val n = s.nextItemNo
            s = s.copy(internedItems = s.internedItems.putting(itemKey, n), nextItemNo = n + 1)
            n
        }
        return s to AccountKey.pack(h, i)
    }

    fun putEdge(edge: LotEdge): RepositoryState {
        val byParent = (edgesByParent[edge.parent] ?: persistentHashMapOf()).putting(edge.child, edge)
        val byChild = (edgesByChild[edge.child] ?: persistentHashMapOf()).putting(edge.parent, edge)
        return copy(
            edgesByParent = edgesByParent.putting(edge.parent, byParent),
            edgesByChild = edgesByChild.putting(edge.child, byChild),
        )
    }

    fun removeEdge(parent: LotId, child: LotId): RepositoryState = copy(
        edgesByParent = dropNested(edgesByParent, parent, child),
        edgesByChild = dropNested(edgesByChild, child, parent),
    )

    fun putPlacement(entry: AccountLot): RepositoryState {
        val interned = intern(entry.holder, entry.lot.itemKey)
        val s = interned.first
        val key = interned.second
        val queue = FifoQueue.from(s.queues[key])
        queue.put(entry)
        return s.withQueue(key, queue)
            .copy(byLot = s.byLot.putting(entry.lot.id, entry))
            .addRemaining(key, entry.remaining.raw)
            .indexAdd(entry.holder, entry.lot.itemKey)
    }

    fun unplace(holder: HolderId, lotId: LotId): RepositoryState {
        val entry = byLot[lotId]?.takeIf { it.holder == holder } ?: return this
        val key = keyOrNull(holder, entry.lot.itemKey) ?: return this
        val queue = FifoQueue.from(queues[key])
        if (queue.remove(lotId) == null) return this
        return withQueue(key, queue)
            .copy(byLot = byLot.removing(lotId))
            .addRemaining(key, -entry.remaining.raw)
            .dropIndexIfEmpty(holder, entry.lot.itemKey, key)
    }

    fun withQueue(key: AccountKey, queue: FifoQueue): RepositoryState =
        copy(queues = if (queue.isEmpty) queues.removing(key) else queues.putting(key, queue.toPersistentList()))

    fun addRemaining(key: AccountKey, delta: Long): RepositoryState {
        if (delta == 0L) return this
        val next = (remainingAt[key] ?: 0L) + delta
        return copy(remainingAt = if (next == 0L) remainingAt.removing(key) else remainingAt.putting(key, next))
    }

    fun indexAdd(holder: HolderId, itemKey: ItemKey): RepositoryState {
        val items = (itemsAt[holder] ?: persistentSetOf()).adding(itemKey)
        val holders = (holdersOf[itemKey] ?: persistentSetOf()).adding(holder)
        return copy(itemsAt = itemsAt.putting(holder, items), holdersOf = holdersOf.putting(itemKey, holders))
    }

    fun dropIndexIfEmpty(holder: HolderId, itemKey: ItemKey, key: AccountKey): RepositoryState {
        if (queues.containsKey(key)) return this
        return copy(
            itemsAt = dropFromSet(itemsAt, holder, itemKey),
            holdersOf = dropFromSet(holdersOf, itemKey, holder),
        )
    }

    private fun <K, I, V> dropNested(
        map: PersistentMap<K, PersistentMap<I, V>>,
        key: K,
        inner: I,
    ): PersistentMap<K, PersistentMap<I, V>> {
        val nested = map[key] ?: return map
        val next = nested.removing(inner)
        return if (next.isEmpty()) map.removing(key) else map.putting(key, next)
    }

    fun <K, E> dropFromSet(
        map: PersistentMap<K, PersistentSet<E>>,
        key: K,
        element: E,
    ): PersistentMap<K, PersistentSet<E>> {
        val set = map[key] ?: return map
        val next = set.removing(element)
        return if (next.isEmpty()) map.removing(key) else map.putting(key, next)
    }
}
