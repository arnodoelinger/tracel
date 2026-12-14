package com.tracel.engine.rollback

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import java.util.BitSet
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Filled from any region thread, read once at the end.
 */
@Suppress("JavaDefaultMethodsNotOverriddenByDelegation")
public class SharedSink<T> private constructor(
    private val queue: ConcurrentLinkedQueue<T>,
) : MutableCollection<T> by queue {
    public constructor() : this(ConcurrentLinkedQueue())

    public fun all(): List<T> = queue.toList()
}

/**
 * Adds [amount] of [itemKey] to what [holder] is down for, a debit being negative.
 */
internal fun MutableMap<HolderId, MutableMap<ItemKey, Long>>.addDelta(holder: HolderId, itemKey: ItemKey, amount: Long) {
    getOrPut(holder) { mutableMapOf() }.merge(itemKey, amount, Long::plus)
}

/** The journal's [completed] entries below [count], as bits. */
internal fun doneBits(completed: Set<Int>, count: Int): BitSet =
    BitSet(count).also { bits -> for (index in completed) if (index in 0 until count) bits.set(index) }
