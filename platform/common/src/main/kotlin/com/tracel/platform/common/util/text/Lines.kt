package com.tracel.platform.common.util.text

import com.tracel.platform.common.util.units.formatCount
import com.tracel.platform.common.util.units.formatMib
import com.tracel.platform.common.util.units.seconds
import net.kyori.adventure.text.Component
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*

private const val INSTANT_MILLIS = 300L

/**
 * A moment, to the minute: short enough for the title of a chest.
 */
internal val STAMP: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

/**
 * How many rows there are.
 */
internal fun rowsLine(locale: Locale, rows: Long): Component =
    tr("common.label.rows", "rows" to formatCount(locale, rows))

/**
 * How much room it takes.
 */
internal fun sizeLine(locale: Locale, bytes: Long): Component =
    tr("common.label.size", "size" to formatMib(locale, bytes))

/**
 * From when to when the records go, `null` if there are none.
 */
internal fun recordsLine(locale: Locale, oldest: Instant?, newest: Instant?): Component? {
    if (oldest == null || newest == null) return null
    val stamp = DateTimeFormatter.ofPattern("d MMM HH:mm", locale).withZone(ZoneId.systemDefault())
    return tr("common.label.records", "from" to stamp.format(oldest), "to" to stamp.format(newest))
}

/**
 * How long it took.
 */
internal fun timeLine(millis: Long): Component = tr(
    "common.label.time",
    "time" to if (millis < INSTANT_MILLIS) tr("rollback.took.instant") else seconds(millis) + "s",
)
