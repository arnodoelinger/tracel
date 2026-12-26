package com.tracel.platform.common.rollback.items

import com.tracel.engine.model.item.ItemKey

/**
 * Slots with things in them, whatever they belong to.
 */
public interface Slots {
    public val size: Int
    public operator fun get(slot: Int): Stack?
    public operator fun set(slot: Int, stack: Stack?)

    /**
     * The slots [stack] may go into, the best ones first.
     */
    public fun slotsFor(stack: Stack): Iterable<Int> = 0..<size

    /**
     * How many of [stack] fit into the [slot].
     */
    public fun limit(slot: Int, stack: Stack): Int = stack.max
}

/**
 * What is in them, by slot.
 */
internal fun Slots.all(): Map<Int, Stack> = buildMap {
    for (slot in 0..<this@all.size) this@all[slot]?.let { put(slot, it) }
}

internal fun Slots.clear() {
    for (slot in all().keys) this[slot] = null
}

/**
 * Puts [amount] of [stack] in: first into the slots it was in [before], as many as were there.
 *
 * @return how many did not fit.
 */
internal fun Slots.give(stack: Stack, amount: Long, before: Map<Int, Long> = emptyMap()): Long {
    var left = amount
    for ([slot, many] in before) left -= put(slot, stack, minOf(left, many))
    val [taken, free] = slotsFor(stack).partition { this[it] != null }
    for (slot in taken + free) {
        if (left <= 0L) break
        left -= put(slot, stack, left)
    }
    return left
}

private fun Slots.put(slot: Int, stack: Stack, amount: Long): Long {
    if (slot !in 0..<size || amount <= 0L) return 0L
    val held = this[slot]
    if (held != null && !(held stacksWith stack)) return 0L
    val there = held?.count ?: 0
    val many = minOf(amount, (limit(slot, stack) - there).toLong())
    if (many <= 0L) return 0L
    this[slot] = stack.of(there + many.toInt())
    return many
}

/**
 * Takes [amount] of [key] out. Every stack taken goes to [out], and what was inside a full bundle
 * to [loose]: the ledger books that apart from the bundle.
 *
 * Empty bundles go before full ones. Short of loose stacks, it takes from inside bundles.
 *
 * @return how many were not there.
 */
internal fun Slots.take(key: ItemKey, amount: Long, out: (Stack) -> Unit, loose: (Stack) -> Unit): Long {
    var left = amount
    for ([slot, stack] in all().entries.sortedBy { it.value.carried.isNotEmpty() }) {
        if (left <= 0L) return 0L
        if (stack.key != key) continue
        val many = minOf(left, stack.count.toLong()).toInt()
        out(stack.of(many))
        this[slot] = if (many < stack.count) stack.of(stack.count - many) else null
        left -= many
        for (inside in stack.carried) inside.stacks(inside.count.toLong() * many).forEach(loose)
    }
    return if (left > 0L) takeCarried(key, left) else left
}

private fun Slots.takeCarried(key: ItemKey, amount: Long): Long {
    var left = amount
    for ([slot, carrier] in all()) {
        if (left <= 0L) break
        if (!carrier.canCarry || carrier.count != 1 || carrier.carried.none { it.key == key }) continue
        this[slot] = carrier.carrying(carrier.carried.mapNotNull { inside ->
            val many = if (inside.key == key) minOf(left, inside.count.toLong()).toInt() else 0
            left -= many
            if (many < inside.count) inside.of(inside.count - many) else null
        })
    }
    return left
}
