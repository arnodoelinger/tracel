package com.tracel.engine.rollback.job

import com.tracel.engine.model.log.SeqSet

/**
 * Which log records a rollback took back, and when.
 */
public interface RolledRecords {
    /**
     * Notes that job [job] took back [seqs] at [millis].
     */
    public suspend fun mark(job: Long, seqs: SeqSet, millis: Long)

    /**
     * Forgets what job [job] took back: its rollback was undone.
     */
    public suspend fun restore(job: Long)

    /**
     * When each of [seqs] was taken back, for those that were.
     */
    public suspend fun of(seqs: Collection<Long>): Map<Long, Long>

    /**
     * The same for a batch read by the million: no box per sequence,
     * going in or coming out.
     */
    public suspend fun at(seqs: LongArray): RolledAt
}

/**
 * When a rollback took a sequence back, [NOT] if none did.
 */
public fun interface RolledAt {
    public fun at(seq: Long): Long

    public companion object {
        public const val NOT: Long = Long.MIN_VALUE
    }
}
