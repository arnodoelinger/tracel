package com.tracel.storage.history

import com.tracel.engine.rollback.RolledAt
import com.tracel.engine.rollback.RolledBack
import com.tracel.model.log.SeqSet
import com.tracel.storage.TracelStorage
import com.tracel.storage.codec.RolledSet
import com.tracel.storage.codec.Tag
import com.tracel.storage.util.eachRow
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Which log records a rollback took back, and when.
 *
 * Kept as a set for every bucket of sequence numbers a job touched, not a row for every record: a rollback of a
 * million records is a few hundred rows.
 */
class StoredRolledBack(private val storage: TracelStorage) : RolledBack {
    private val decoded = ConcurrentHashMap<Long, List<RolledMarks.Mark>>()
    private val writes = AtomicLong()

    override suspend fun mark(job: Long, seqs: SeqSet, millis: Long) {
        try {
            markAll(job, seqs, millis)
        } finally {
            forget()
        }
    }

    private suspend fun markAll(job: Long, seqs: SeqSet, millis: Long) {
        val places = seqs.places()
        var from = 0
        while (from < places.size) {
            from = storage.write {
                var at = from
                var buckets = 0
                while (at < places.size && buckets < CHUNK) {
                    val bucket = RolledSet.bucketOf(places[at] shl 6)
                    val key = Tag.ROLLED_SET[bucket, job]
                    val slots = RolledSet.slots(get(key))
                    while (at < places.size && RolledSet.bucketOf(places[at] shl 6) == bucket) {
                        val word = (places[at] and 63).toInt()
                        slots[word] = slots[word] or seqs.word(places[at++])
                    }
                    put(key, RolledSet.encode(millis, slots))
                    put(Tag.ROLLED_SET_JOB[job, bucket], ByteArray(0))
                    buckets++
                }
                at
            }
        }
    }

    /**
     * Forgets what job [job] took back: its rollback was undone.
     */
    override suspend fun restore(job: Long) {
        try {
            restoreAll(job)
        } finally {
            forget()
        }
    }

    private fun forget() {
        writes.incrementAndGet()
        decoded.clear()
    }

    private suspend fun restoreAll(job: Long) {
        do {
            val done = storage.write {
                val buckets = LongArrayList(CHUNK)
                eachRow(Tag.ROLLED_SET_JOB[job]) { cursor ->
                    if (buckets.size < CHUNK) buckets.add(cursor.keyU64(9))
                }
                for (bucket in buckets.toLongArray()) {
                    delete(Tag.ROLLED_SET[bucket, job])
                    delete(Tag.ROLLED_SET_JOB[job, bucket])
                }
                buckets.size < CHUNK
            }
        } while (!done)
    }

    override suspend fun of(seqs: Collection<Long>): Map<Long, Long> {
        if (seqs.isEmpty()) return emptyMap()
        val sorted = LongArray(seqs.size)
        var n = 0
        for (seq in seqs) sorted[n++] = seq
        return marks(sorted)
    }

    override suspend fun at(seqs: LongArray): RolledAt = marks(seqs.copyOf())

    private suspend fun marks(sorted: LongArray): RolledMarks {
        sorted.sort()
        val n = sorted.size
        val seen = writes.get()
        return storage.read {
            val buckets = Long2ObjectOpenHashMap<List<RolledMarks.Mark>>()
            var from = 0
            while (from < n) {
                val bucket = RolledSet.bucketOf(sorted[from])
                var to = from + 1
                while (to < n && RolledSet.bucketOf(sorted[to]) == bucket) to++
                val marks = decoded[bucket] ?: ArrayList<RolledMarks.Mark>(1).also { marks ->
                    eachRow(Tag.ROLLED_SET[bucket]) { cursor ->
                        val value = cursor.value()
                        marks += RolledMarks.Mark(RolledSet.millis(value), RolledSet.slots(value))
                    }
                    marks.sortByDescending { it.millis }
                    if (writes.get() == seen) {
                        if (decoded.size >= DECODED) decoded.clear()
                        decoded[bucket] = marks
                    }
                }
                if (marks.isNotEmpty()) buckets.put(bucket, marks)
                from = to
            }
            RolledMarks(sorted, buckets)
        }
    }

    companion {
        private const val CHUNK = 1_000
        private const val DECODED = 1 shl 16
    }
}
