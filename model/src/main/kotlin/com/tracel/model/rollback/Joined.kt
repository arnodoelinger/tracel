package com.tracel.model.rollback

/**
 * [parts] one after another, read through and never copied: a million steps handed from one stage to the next
 * were copied at every hand. The parts must not change while this is read.
 */
public class Joined<T> private constructor(private val parts: List<List<T>>) : AbstractList<T>(), RandomAccess {
    private val starts = IntArray(parts.size + 1).also { for (i in parts.indices) it[i + 1] = it[i] + parts[i].size }

    override val size: Int get() = starts[parts.size]

    override fun get(index: Int): T {
        if (index !in 0..<size) throw IndexOutOfBoundsException("$index of $size")
        var low = 0
        var high = parts.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= index) low = mid else high = mid - 1
        }
        return parts[low][index - starts[low]]
    }

    override fun iterator(): Iterator<T> = object : Iterator<T> {
        private var part = 0
        private var inner: Iterator<T> = parts.firstOrNull()?.iterator() ?: emptyList<T>().iterator()

        override fun hasNext(): Boolean {
            while (!inner.hasNext()) {
                if (++part >= parts.size) return false
                inner = parts[part].iterator()
            }
            return true
        }

        override fun next(): T = if (hasNext()) inner.next() else throw NoSuchElementException()
    }

    companion {
        /**
         * [parts] as one list: the one part itself when only one has anything in it.
         */
        public fun <T> of(parts: List<List<T>>): List<T> {
            val some = parts.filter { it.isNotEmpty() }
            return when (some.size) {
                0 -> emptyList()
                1 -> some[0]
                else -> Joined(some.flatMap { if (it is Joined<T>) it.parts else listOf(it) })
            }
        }

        /**
         * [first] then [second], see [of].
         */
        public fun <T> of(first: List<T>, second: List<T>): List<T> = of(listOf(first, second))
    }
}
