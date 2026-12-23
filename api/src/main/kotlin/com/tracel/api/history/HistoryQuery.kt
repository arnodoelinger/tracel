package com.tracel.api.history

import com.tracel.api.Unstable
import com.tracel.api.world.LookupArea
import java.time.Instant
import java.util.function.Consumer

/**
 * Where, when and [what] to read.
 *
 * @since 1.0.x
 */
@Unstable
public data class HistoryQuery(
    public val area: LookupArea = LookupArea.Server,
    public val since: Instant? = null,
    public val until: Instant? = null,
    public val what: What = What(),
) {
    /**
     * What an addon's flag narrows a command by. It only builds; nothing is read yet.
     */
    public class Builder(start: HistoryQuery = HistoryQuery()) {
        /**
         * What has been built so far.
         */
        public var query: HistoryQuery = start; private set

        /**
         * Only inside [area].
         */
        public fun within(area: LookupArea) {
            query = query.copy(area = area)
        }

        /**
         * Only what happened at [instant] or later.
         */
        public fun since(instant: Instant) {
            query = query.copy(since = instant)
        }

        /**
         * Only what happened at [instant] or earlier.
         */
        public fun until(instant: Instant) {
            query = query.copy(until = instant)
        }

        /**
         * Only the records [build] names.
         */
        @JvmSynthetic
        public fun what(build: What.Builder.() -> Unit) {
            query = query.copy(what = query.what.with(build))
        }

        /**
         * [what], for `Java`.
         */
        public fun what(build: Consumer<What.Builder>): Unit = what { build.accept(this) }
    }

    /**
     * This query, narrowed further by [build].
     */
    public fun with(build: Builder.() -> Unit): HistoryQuery = Builder(this).apply(build).query
}
