package com.tracel.engine.log

/**
 * Which log records a rollback took back, and when.
 */
public interface RolledBack {
    /**
     * Notes that job [job] took back [seqs] at [millis].
     */
    public suspend fun mark(job: Long, seqs: LongArray, millis: Long)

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
    public suspend fun at(seqs: LongArray): RolledAt {
        val marks = of(seqs.asList())
        return RolledAt { seq -> marks[seq] ?: RolledAt.NOT }
    }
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
