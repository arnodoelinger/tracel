package com.tracel.api.history

import com.tracel.api.TracelDsl
import com.tracel.api.Unstable
import com.tracel.api.world.LookupArea
import java.time.Instant
import java.util.function.Consumer
import kotlin.time.Duration
import kotlin.time.toJavaDuration
import java.time.Duration as JavaDuration

/**
 * The receiver of a `read` block.
 *
 * @since 1.0.x
 */
@Unstable
@TracelDsl
public class Reading(
    public var since: Instant? = null,
    what: What = What(),
) {
    /**
     * Only what happened then or earlier.
     */
    public var until: Instant? = null

    /**
     * Which records.
     */
    public var what: What = what; private set

    /**
     * Only the records [build] names.
     */
    @JvmSynthetic
    public fun what(build: What.Builder.() -> Unit) {
        what = what.with(build)
    }

    /**
     * [what], for `Java`.
     */
    public fun what(build: Consumer<What.Builder>): Unit = what { build.accept(this) }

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
