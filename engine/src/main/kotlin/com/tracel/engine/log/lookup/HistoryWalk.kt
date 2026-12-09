package com.tracel.engine.log.lookup

/**
 * History walk.
 */
public fun interface HistoryWalk<T> {
    /**
     * At most about [max] entries after the last ones, newest first.
     */
    public suspend fun next(max: Int): List<T>

    public companion object {
        public fun <T> reading(
            belowMillis: Long,
            belowSeq: Long,
            millis: (T) -> Long,
            seq: (T) -> Long,
            all: suspend () -> List<T>,
        ): HistoryWalk<T> {
            var left: List<T>? = null
            var at = 0
            return HistoryWalk { max ->
                val rows = left ?: all()
                    .filter { millis(it) < belowMillis || (millis(it) == belowMillis && seq(it) < belowSeq) }
                    .sortedWith(compareByDescending(millis).thenByDescending(seq))
                    .also { left = it }
                val to = minOf(rows.size, at + max)
                rows.subList(at, to).toList().also { at = to }
            }
        }
    }
}
