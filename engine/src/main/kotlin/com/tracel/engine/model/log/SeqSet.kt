package com.tracel.engine.model.log

/**
 * A set of sequence numbers, a bit each: a million neighbors take a quarter of a megabyte.
 */
public class SeqSet {
    private var places = LongArray(64)
    private var words = LongArray(64)
    private var used = 0
    private var count = 0

    public val size: Int get() = count

    public operator fun contains(seq: Long): Boolean = word(seq ushr 6) and (1L shl seq.toInt()) != 0L

    public operator fun plusAssign(seq: Long): Unit = add(seq ushr 6, 1L shl seq.toInt())

    /**
     * Adds up to 64 neighbors at once.
     */
    public fun add(place: Long, word: Long) {
        if (word == 0L) return
        var slot = slotOf(place)
        if (words[slot] == 0L) {
            if (++used * 2 > words.size) {
                grow()
                slot = slotOf(place)
            }
            places[slot] = place
        }
        count += (word and words[slot].inv()).countOneBits()
        words[slot] = words[slot] or word
    }

    /**
     * Where the set has anything, ascending: 64 numbers to a place, read with [word].
     */
    public fun places(): LongArray {
        val out = LongArray(used)
        var n = 0
        for (slot in words.indices) if (words[slot] != 0L) out[n++] = places[slot]
        out.sort()
        return out
    }

    /**
     * The 64 numbers from `place * 64` on, a bit each.
     */
    public fun word(place: Long): Long = words[slotOf(place)]

    private fun slotOf(place: Long): Int {
        val mask = words.size - 1
        val h = place * -7046029254386353131L
        var slot = (h ushr 32).toInt() and mask
        while (words[slot] != 0L && places[slot] != place) slot = (slot + 1) and mask
        return slot
    }

    private fun grow() {
        val oldPlaces = places
        val oldWords = words
        places = LongArray(oldWords.size * 2)
        words = LongArray(oldWords.size * 2)
        for (i in oldWords.indices) {
            if (oldWords[i] == 0L) continue
            val slot = slotOf(oldPlaces[i])
            places[slot] = oldPlaces[i]
            words[slot] = oldWords[i]
        }
    }

    companion {
        public fun of(vararg seqs: Long): SeqSet = SeqSet().also { set -> for (seq in seqs) set += seq }
    }
}
