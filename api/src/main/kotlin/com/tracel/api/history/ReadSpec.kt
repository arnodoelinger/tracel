package com.tracel.api.history

import com.tracel.api.TracelDsl
import com.tracel.api.world.LookupArea
import java.time.Instant
import java.util.function.Consumer
import kotlin.time.Duration
import kotlin.time.toJavaDuration
import java.time.Duration as JavaDuration

/**
 * The receiver of a `read` block.
 *
 * @param what which records to begin with.
 *
 * @property since only what happened then or later, or `null` for the very beginning.
 *
 * @since 1.0.x
 */
@TracelDsl
public class ReadSpec(
    public var since: Instant? = null,
    what: RecordFilter = RecordFilter(),
) {
    /**
     * Only what happened then or earlier.
     *
     * `null` for up to now.
     */
    public var until: Instant? = null

    /**
     * Which records.
     */
    public var what: RecordFilter = what; private set

    /**
     * Only the records [build] names.
     *
     * @param build names the records, on top of what is named already.
     */
    @JvmSynthetic
    public fun what(build: RecordFilter.Builder.() -> Unit) {
        what = what.with(build)
    }

    /**
     * [what], for `Java`.
     *
     * @param build names the records, on top of what is named already.
     */
    public fun what(build: Consumer<RecordFilter.Builder>): Unit = what { build.accept(this) }

    internal fun of(area: LookupArea) = HistoryQuery(
        area = area,
        since = since,
        until = until,
        what = what,
    )
}

internal fun ago(last: Duration): Instant = ago(last.toJavaDuration())

internal fun ago(last: JavaDuration): Instant {
    require(last.isPositive) { "The time to look back must be more than nothing, was $last." }
    return Instant.now().minus(last)
}
