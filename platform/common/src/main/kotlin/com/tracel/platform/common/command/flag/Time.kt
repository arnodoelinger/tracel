package com.tracel.platform.common.command.flag

import com.tracel.platform.common.util.text.joined
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.MILLIS_PER_DAY
import com.tracel.platform.common.util.units.MILLIS_PER_HOUR
import com.tracel.platform.common.util.units.MILLIS_PER_MINUTE
import com.tracel.platform.common.util.units.MILLIS_PER_SECOND
import com.tracel.platform.common.util.units.MILLIS_PER_WEEK
import com.tracel.platform.common.util.units.parseDuration
import net.kyori.adventure.text.Component
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private val DATE = Regex("""\d{4}-\d{2}-\d{2}""")
private val DATE_TIME = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?""")

private val SPANS = listOf(
    MILLIS_PER_WEEK to "week",
    MILLIS_PER_DAY to "day",
    MILLIS_PER_HOUR to "hour",
    MILLIS_PER_MINUTE to "minute",
    MILLIS_PER_SECOND to "second",
)

internal const val WORLDGEN: String = "worldgen"

/**
 * A stretch of time, in epoch milliseconds. An open end is `null`.
 */
internal data class Window(val since: Long?, val until: Long?)

/**
 * What `t:` says: `1h30m`, `today`, `2026-01-31`, or `3d..1d`.
 */
internal fun parseWindow(value: String, now: Long): Window? {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    fun start(date: LocalDate): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()
    fun day(date: LocalDate) = Window(start(date), start(date.plusDays(1)) - 1)
    fun date(text: String): LocalDate? =
        if (DATE matches text) runCatching { LocalDate.parse(text) }.getOrNull() else null

    fun point(text: String): Long? = when {
        DATE matches text -> date(text)?.let(::start)
        DATE_TIME matches text ->
            runCatching { LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli() }.getOrNull()

        else -> parseDuration(text)?.let { now - it }
    }

    return when {
        value == "forever" || value == WORLDGEN -> Window(0, null)
        value == "today" -> Window(start(today), null)
        value == "yesterday" -> day(today.minusDays(1))
        DATE matches value -> date(value)?.let(::day)
        ".." in value -> {
            val from = point(value.substringBefore("..")) ?: return null
            val last = value.substringAfter("..")
            val to = (if (DATE matches last) date(last)?.let(::day)?.until else point(last)) ?: return null
            Window(minOf(from, to), maxOf(from, to))
        }

        else -> parseDuration(value)?.let { Window(now - it, now) }
    }
}

/**
 * `1h30m` as "1 hour 30 minutes", or `null` if [text] is no duration.
 */
internal fun spanOf(text: String): Component? {
    var left = parseDuration(text) ?: return null
    val parts = ArrayList<Component>()
    for ([millis, noun] in SPANS) {
        val n = left / millis
        left %= millis
        if (n > 0) parts += tr("suggest.span.$noun", "count" to n)
    }
    return if (parts.isEmpty()) null else parts.joined(" ")
}
