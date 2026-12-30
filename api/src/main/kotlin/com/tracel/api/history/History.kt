package com.tracel.api.history

import com.tracel.api.internal.async
import com.tracel.api.result.Result
import com.tracel.api.result.TracelException
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.CompletableFuture

/**
 * The answer to one [HistoryQuery], read lazily, newest first.
 *
 * Nothing is read until [records] is collected or [page] is called, and each
 * read sees history as it is then.
 *
 * @see HistoryReads.read
 *
 * @since 1.0.x
 */
public interface History {
    /**
     * What this history reads.
     */
    public val query: HistoryQuery

    /**
     * Every record, read a page at a time as it is collected.
     *
     * A read that fails ends the flow with a [TracelException] carrying the
     * [HistoryReadError]; use [page] to get it as a [Result] instead.
     */
    public val records: Flow<HistoryRecord>

    /**
     * At most about [size] records older than [from], or the newest
     * when [from] is `null`.
     *
     * The flows of one transaction are never split, so a page can run
     * a little past [size].
     *
     * Fails with:
     * - [HistoryReadError.Unsupported] when [size] is not positive, or the query
     * asks for something history cannot answer;
     * - [HistoryReadError.Failed] when the read broke.
     *
     * @param from where to start: [HistoryPage.next] of the page before, or `null`
     * for the first.
     * @param size about how many records to read.
     *
     * @return the records, and where the next page starts.
     */
    public suspend fun page(from: HistoryCursor? = null, size: Int = DEFAULT_PAGE): Result<HistoryPage, HistoryReadError>

    /**
     * [page] for `Java`.
     *
     * @param from where to start, or `null` for the first page.
     * @param size about how many records to read.
     *
     * @return completes with what [page] returns.
     */
    public fun pageAsync(from: HistoryCursor?, size: Int): CompletableFuture<Result<HistoryPage, HistoryReadError>> =
        async { page(from, size) }

    /**
     * Everything older than [from], or all of it when [from] is `null`, for a reader
     * that only counts or groups.
     *
     * @param from where to start, or `null` for the newest.
     */
    public fun scan(from: HistoryCursor? = null): HistoryScan

    public companion object {
        /**
         * How many records a page has unless told otherwise.
         */
        public const val DEFAULT_PAGE: Int = 100
    }
}

/**
 * One page of a [History]: the [records], and where the next page starts,
 * `null` after the last.
 *
 * @property records what was found, newest first.
 * @property next what to give [History.page] for the page after this one.
 *
 * @since 1.0.x
 */
public data class HistoryPage(public val records: List<HistoryRecord>, public val next: HistoryCursor?)
