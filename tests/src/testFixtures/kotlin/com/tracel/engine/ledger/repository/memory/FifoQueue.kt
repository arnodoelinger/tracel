package com.tracel.engine.ledger.repository.memory

import com.tracel.engine.model.lot.AccountLot
import com.tracel.engine.model.lot.LotId
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf

internal class FifoQueue {
    private class Node(var entry: AccountLot) {
        var prev: Node? = null
        var next: Node? = null
    }

    private val byLot = HashMap<LotId, Node>()
    private var head: Node? = null
    private var tail: Node? = null

    val isEmpty: Boolean get() = head == null

    fun peekFirst(): AccountLot? = head?.entry

    fun pollFirst(): AccountLot? {
        val node = head ?: return null
        unlink(node)
        return node.entry
    }

    fun put(entry: AccountLot) {
        val existing = byLot[entry.lot.id]
        if (existing != null) {
            existing.entry = entry
            return
        }
        val node = Node(entry)
        byLot[entry.lot.id] = node
        insertBySeq(node)
    }

    fun replaceLot(retired: LotId, replacement: AccountLot) {
        val node = byLot.remove(retired) ?: return
        node.entry = replacement
        byLot[replacement.lot.id] = node
    }

    fun remove(lotId: LotId): AccountLot? {
        val node = byLot[lotId] ?: return null
        unlink(node)
        return node.entry
    }

    fun merge(
        other: FifoQueue,
        rewrite: (AccountLot) -> AccountLot,
        onMoved: (AccountLot) -> Unit,
    ) {
        var cur = other.head
        while (cur != null) {
            val next = cur.next
            other.unlink(cur)
            val rewritten = rewrite(cur.entry)
            cur.entry = rewritten
            byLot[rewritten.lot.id] = cur
            insertBySeq(cur)
            onMoved(rewritten)
            cur = next
        }
    }

    fun toPersistentList(): PersistentList<AccountLot> {
        val builder = persistentListOf<AccountLot>().builder()
        var cur = head
        while (cur != null) {
            builder.add(cur.entry)
            cur = cur.next
        }
        return builder.build()
    }

    private fun insertBySeq(node: Node) {
        val seq = node.entry.fifoSeq.raw
        val last = tail
        if (last == null) {
            head = node
            tail = node
            return
        }
        if (seq >= last.entry.fifoSeq.raw) {
            last.next = node
            node.prev = last
            tail = node
            return
        }
        val first = head ?: return
        if (seq <= first.entry.fifoSeq.raw) {
            node.next = first
            first.prev = node
            head = node
            return
        }
        var cur = last.prev
        while (cur != null && cur.entry.fifoSeq.raw > seq) cur = cur.prev
        val after = cur ?: return
        val next = after.next
        node.prev = after
        node.next = next
        after.next = node
        next?.prev = node
    }

    private fun unlink(node: Node) {
        val prev = node.prev
        val next = node.next
        if (prev != null) prev.next = next else head = next
        if (next != null) next.prev = prev else tail = prev
        node.prev = null
        node.next = null
        byLot.remove(node.entry.lot.id)
    }

    companion {
        fun from(list: PersistentList<AccountLot>?): FifoQueue {
            val queue = FifoQueue()
            if (list != null) for (entry in list) queue.put(entry)
            return queue
        }
    }
}
