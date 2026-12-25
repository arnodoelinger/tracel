package com.tracel.api.history

import com.tracel.api.Unstable
import com.tracel.api.internal.async
import com.tracel.api.result.Res
import java.util.concurrent.CompletableFuture

/**
 * A [History] walked down newest first without a record for every row:
 * for counting and grouping a lot of it, fast.
 *
 * For one reader at a time.
 *
 * @since 1.0.x
 */
@Unstable
public interface HistorySkim {
    /**
     * The next rows down, or `null` after the last. After an error, start a new one.
     */
    public suspend fun next(): Res<SkimPage?, HistoryReadError>

    /**
     * [next] for `Java`.
     */
    public fun nextAsync(): CompletableFuture<Res<SkimPage?, HistoryReadError>> = async { next() }
}

/**
 * [size] rows of a [HistorySkim], newest first.
 *
 * Rows that tell the same story share one of [samples]: who did what to what is true of
 * each of them, while its time, its place and when it was rolled back are one row's own.
 * The time of a row is its [millis].
 *
 * @since 1.0.x
 */
@Unstable
public class SkimPage(
    public val size: Int,
    private val millis: LongArray,
    private val seqs: LongArray,
    private val shown: IntArray,
    public val samples: List<List<HistoryRecord>>,
) {
    /**
     * When row [i] happened.
     */
    public fun millis(i: Int): Long = millis[i]

    /**
     * The log's own sequence of row [i].
     */
    public fun seq(i: Int): Long = seqs[i]

    /**
     * Which of [samples] row [i] is: one record, or every flow of one transaction.
     */
    public fun sample(i: Int): Int = shown[i]
}
