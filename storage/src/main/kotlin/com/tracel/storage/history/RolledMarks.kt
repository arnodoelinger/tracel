package com.tracel.storage.history

import com.tracel.engine.rollback.job.RolledAt
import com.tracel.storage.codec.RolledSet
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap

/**
 * When each of [asked] was taken back, read straight off the bucket bitmaps
 */
internal class RolledMarks(
    private val asked: LongArray,
    private val buckets: Long2ObjectOpenHashMap<List<Mark>>,
) : AbstractMap<Long, Long>(), RolledAt {
    class Mark(val millis: Long, val slots: LongArray)

    override fun get(key: Long): Long? = at(key).takeIf { it != RolledAt.NOT }

    // Marks come newest first, so the first that holds the slot is the answer
    override fun at(seq: Long): Long {
        val marks = buckets.get(RolledSet.bucketOf(seq)) ?: return RolledAt.NOT
        val slot = RolledSet.slotOf(seq)
        for (mark in marks) if (RolledSet.has(mark.slots, slot)) return mark.millis
        return RolledAt.NOT
    }

    override fun containsKey(key: Long): Boolean = get(key) != null

    override val entries: Set<Map.Entry<Long, Long>> by lazy {
        val out = LinkedHashMap<Long, Long>()
        for (seq in asked) get(seq)?.let { out[seq] = it }
        out.entries
    }
}
