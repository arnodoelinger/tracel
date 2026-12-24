package com.tracel.storage.ledger

import it.unimi.dsi.fastutil.Arrays
import it.unimi.dsi.fastutil.longs.LongArrayList

/**
 * Lots on their way into a queue, before they are cut into packs.
 */
internal class PackEntries {
    private val lots = LongArrayList()
    private val remaining = LongArrayList()
    private val fifo = LongArrayList()

    val size: Int get() = lots.size

    fun fifo(at: Int): Long = fifo.getLong(at)

    fun add(lot: Long, left: Long, at: Long) {
        lots.add(lot)
        remaining.add(left)
        fifo.add(at)
    }

    fun add(pack: LotPack, i: Int) = add(pack.lots[i], pack.remaining[i], pack.fifo[i])

    fun add(from: PackEntries, i: Int) = add(from.lots.getLong(i), from.remaining.getLong(i), from.fifo.getLong(i))

    fun sort() {
        Arrays.quickSort(0, size, { a, b -> fifo.getLong(a).compareTo(fifo.getLong(b)) }) { a, b ->
            lots.swap(a, b)
            remaining.swap(a, b)
            fifo.swap(a, b)
        }
    }

    fun pack(id: Long, holderId: Int, itemKeyId: Int, from: Int, to: Int): LotPack = LotPack(
        id = id,
        holderId = holderId,
        itemKeyId = itemKeyId,
        lots = lots.elements().copyOfRange(from, to),
        remaining = remaining.elements().copyOfRange(from, to),
        fifo = fifo.elements().copyOfRange(from, to),
    )

    private fun LongArrayList.swap(a: Int, b: Int) {
        val held = getLong(a)
        set(a, getLong(b))
        set(b, held)
    }

    companion {
        fun of(pack: LotPack): PackEntries = PackEntries().also { for (i in 0 until pack.size) it.add(pack, i) }
    }
}
