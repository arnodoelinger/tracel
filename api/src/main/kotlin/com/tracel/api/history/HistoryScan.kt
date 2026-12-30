package com.tracel.api.history

import com.tracel.api.internal.async
import com.tracel.api.result.Result
import java.util.concurrent.CompletableFuture

/**
 * A [History] walked down newest first without a record for every row:
 * for counting and grouping a lot of it, fast.
 *
 * For one reader at a time.
 *
 * @since 1.0.x
 */
public interface HistoryScan {
    /**
     * The next rows down, or `null` after the last. After an error, start a new one.
     *
     * @return the rows, or the error that ended the walk
     */
    public suspend fun next(): Result<ScanPage?, HistoryReadError>

    /**
     * [next] for `Java`.
     *
     * @return completes with what [next] returns
     */
    public fun nextAsync(): CompletableFuture<Result<ScanPage?, HistoryReadError>> = async { next() }
}

/**
 * [size] rows of a [HistoryScan], newest first.
 *
 * Rows that tell the same story share one of [samples]: who did what to what is true of
 * each of them, while its time, its place and when it was rolled back are one row's own.
 * The time of a row is its [millis].
 *
 * @property size how many rows there are.
 * @property samples what the rows share; [sample] tells which one a row is.
 *
 * @since 1.0.x
 */
public class ScanPage(
    public val size: Int,
    private val millis: LongArray,
    private val seqs: LongArray,
    private val shown: IntArray,
    public val samples: List<List<HistoryRecord>>,
) {
    /**
     * When row [i] happened.
     *
     * @param i the row, from `0` until [size].
     *
     * @return milliseconds since the epoch.
     */
    public fun millis(i: Int): Long = millis[i]

    /**
     * The log's own sequence of row [i].
     *
     * @param i the row, from `0` until [size].
     */
    public fun seq(i: Int): Long = seqs[i]

    /**
     * Which of [samples] row [i] is: one record, or every flow of one transaction.
     *
     * @param i the row, from `0` until [size].
     *
     * @return an index into [samples].
     */
    public fun sample(i: Int): Int = shown[i]
}
