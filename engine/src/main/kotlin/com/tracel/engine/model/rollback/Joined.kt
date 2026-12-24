package com.tracel.engine.model.rollback

public class Joined<T> private constructor(internal val parts: List<List<T>>) : AbstractList<T>(), RandomAccess {
    private val starts = IntArray(parts.size + 1).also { for (i in parts.indices) it[i + 1] = it[i] + parts[i].size }

    override val size: Int get() = starts[parts.size]

    override fun get(index: Int): T {
        val part = partOf(index)
        return parts[part][index - starts[part]]
    }

    override fun subList(fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex == size) return super.subList(fromIndex, toIndex)
        val part = partOf(fromIndex)
        if (toIndex > starts[part + 1]) return super.subList(fromIndex, toIndex)
        return parts[part].subList(fromIndex - starts[part], toIndex - starts[part])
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

    @Suppress("ReplaceManualRangeWithIndicesCalls")
    private fun partOf(index: Int): Int {
        if (index !in 0..<size) throw IndexOutOfBoundsException("$index of $size")
        var low = 0
        var high = parts.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (starts[mid] <= index) low = mid else high = mid - 1
        }
        return low
    }

    companion {
        public fun <T> of(parts: List<List<T>>): List<T> {
            val some = parts.filter { it.isNotEmpty() }
            return when (some.size) {
                0 -> emptyList()
                1 -> some[0]
                else -> Joined(some.flatMap { if (it is Joined<T>) it.parts else listOf(it) })
            }
        }

        public fun <T> of(first: List<T>, second: List<T>): List<T> = of(listOf(first, second))
    }
}

/**
 * The lists this one was joined from, or just itself.
 */
public fun <T> List<T>.parts(): List<List<T>> = (this as? Joined<T>)?.parts ?: listOf(this)
