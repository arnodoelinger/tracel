package com.tracel.engine.log.lookup

/**
 * One lookup read a batch at a time, newest first.
 */
public fun interface HistoryWalk<T> {
    /**
     * At most about [max] entries after the last ones, newest first.
     */
    public suspend fun next(max: Int): List<T>
}
