package com.tracel.api.history

import com.tracel.api.world.LookupArea
import java.time.Instant
import java.util.function.Consumer

/**
 * Where, when and [what] to read.
 *
 * @property area where to look, every world by default.
 * @property since only what happened then or later, or `null` for the very beginning.
 * @property until only what happened then or earlier, or `null` for up to now.
 * @property what which records to read.
 *
 * @since 1.0.x
 */
public data class HistoryQuery(
    public val area: LookupArea = LookupArea.Server,
    public val since: Instant? = null,
    public val until: Instant? = null,
    public val what: RecordFilter = RecordFilter(),
) {
    /**
     * What an addon's flag narrows a command by. It only builds; nothing is read yet.
     *
     * @param start the query to begin with.
     */
    public class Builder(start: HistoryQuery = HistoryQuery()) {
        /**
         * What has been built so far.
         */
        public var query: HistoryQuery = start; private set

        /**
         * Only inside [area].
         *
         * @param area the only place to look; it replaces the one before.
         */
        public fun within(area: LookupArea) {
            query = query.copy(area = area)
        }

        /**
         * Only what happened at [instant] or later.
         *
         * @param instant the earliest moment, included.
         */
        public fun since(instant: Instant) {
            query = query.copy(since = instant)
        }

        /**
         * Only what happened at [instant] or earlier.
         *
         * @param instant the latest moment, included.
         */
        public fun until(instant: Instant) {
            query = query.copy(until = instant)
        }

        /**
         * Only the records [build] names.
         *
         * @param build names the records, on top of what is named already.
         */
        @JvmSynthetic
        public fun what(build: RecordFilter.Builder.() -> Unit) {
            query = query.copy(what = query.what.with(build))
        }

        /**
         * [what], for `Java`.
         *
         * @param build names the records, on top of what is named already.
         */
        public fun what(build: Consumer<RecordFilter.Builder>): Unit = what { build.accept(this) }
    }

    /**
     * This query, narrowed further by [build].
     *
     * @param build what to change.
     *
     * @return a new query; this one stays as it is.
     */
    public fun with(build: Builder.() -> Unit): HistoryQuery = Builder(this).apply(build).query
}
