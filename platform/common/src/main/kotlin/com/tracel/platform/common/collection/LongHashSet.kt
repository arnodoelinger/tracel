package com.tracel.platform.common.collection

/**
 * A set of longs without a boxed `Long` per element: open addressing over a primitive array.
 */
public class LongHashSet(expected: Int = 16) {
    private var keys: LongArray
    private var used: BooleanArray
    private var mask: Int

    public var size: Int = 0; private set

    init {
        @Suppress("CANBEVAL")
        var capacity = 16
        while (capacity < expected * 2) capacity = capacity shl 1
        keys = LongArray(capacity)
        used = BooleanArray(capacity)
        mask = capacity - 1
    }

    /**
     * @return `true` if [value] was not in the set before.
     */
    public fun add(value: Long): Boolean {
        var slot = slotOf(value)
        while (used[slot]) {
            if (keys[slot] == value) return false
            slot = (slot + 1) and mask
        }
        if ((size + 1) * 2 > keys.size) {
            grow()
            slot = slotOf(value)

            while (used[slot]) {
                slot = (slot + 1) and mask
            }
        }
        keys[slot] = value
        used[slot] = true
        size++
        return true
    }

    /**
     * @return `true` if [value] was in the set before.
     */
    public operator fun contains(value: Long): Boolean {
        var slot = slotOf(value)
        while (used[slot]) {
            if (keys[slot] == value) return true
            slot = (slot + 1) and mask
        }
        return false
    }

    /**
     * Adds [value] to the set.
     */
    public operator fun plusAssign(value: Long) {
        add(value)
    }

    /**
     * Calls [visit] with every value, in no order you should rely on.
     */
    public inline fun forEach(visit: (Long) -> Unit) {
        val keys = keys()
        val used = used()
        for (i in keys.indices) if (used[i]) visit(keys[i])
    }

    /**
     * Every value, in no order you should rely on.
     */
    public fun toLongArray(): LongArray {
        val out = LongArray(size)
        var n = 0
        forEach { out[n++] = it }
        return out
    }

    @PublishedApi
    internal fun keys(): LongArray = keys

    @PublishedApi
    internal fun used(): BooleanArray = used

    private fun slotOf(value: Long): Int {
        var h = value * -7046029254386353131L
        h = h xor (h ushr 29)
        return (h xor (h ushr 32)).toInt() and mask
    }

    private fun grow() {
        val oldKeys = keys
        val oldUsed = used
        keys = LongArray(oldKeys.size shl 1)
        used = BooleanArray(oldKeys.size shl 1)
        mask = keys.size - 1
        size = 0
        for (i in oldKeys.indices) if (oldUsed[i]) add(oldKeys[i])
    }
}
