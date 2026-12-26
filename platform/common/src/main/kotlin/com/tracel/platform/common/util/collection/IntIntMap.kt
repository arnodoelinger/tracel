package com.tracel.platform.common.util.collection

/**
 * `Int` keys, to `Int` values, without a box in sight.
 */
public class IntIntMap {
    private var keys = IntArray(INITIAL) { EMPTY }
    private var values = IntArray(INITIAL)

    public var size: Int = 0; private set

    public fun put(key: Int, value: Int) {
        if ((size + 1) * 2 > keys.size) grow()
        var at = slot(key, keys.size)
        while (keys[at] != EMPTY && keys[at] != key) at = (at + 1) and (keys.size - 1)
        if (keys[at] == EMPTY) {
            keys[at] = key
            size++
        }
        values[at] = value
    }

    public fun forEach(visit: (Int, Int) -> Unit) {
        for (i in keys.indices) if (keys[i] != EMPTY) visit(keys[i], values[i])
    }

    private fun grow() {
        val old = keys
        val oldValues = values
        keys = IntArray(old.size * 2) { EMPTY }
        values = IntArray(old.size * 2)
        size = 0
        for (i in old.indices) if (old[i] != EMPTY) put(old[i], oldValues[i])
    }

    private fun slot(key: Int, length: Int): Int = ((key * -1640531535) ushr 7) and (length - 1)

    companion {
        private const val EMPTY = -1
        private const val INITIAL = 16
    }
}
