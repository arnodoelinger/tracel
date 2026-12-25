package com.tracel.platform.common.util.units

import java.time.Instant
import java.util.*

private val DURATION = Regex("""((\d+)(ms|[smhdw]))+""")
private val DURATION_PART = Regex("""(\d+)(ms|[smhdw])""")

public const val MILLIS_PER_SECOND: Long = 1_000L
public const val MILLIS_PER_MINUTE: Long = 60 * MILLIS_PER_SECOND
public const val MILLIS_PER_HOUR: Long = 60 * MILLIS_PER_MINUTE
public const val MILLIS_PER_DAY: Long = 24 * MILLIS_PER_HOUR
public const val MILLIS_PER_WEEK: Long = 7 * MILLIS_PER_DAY

public fun parseDuration(text: String): Long? {
    if (!DURATION.matches(text)) return null
    var total = 0L
    for (part in DURATION_PART.findAll(text)) {
        val [amount, unit] = part.destructured
        val n = amount.toLongOrNull() ?: return null
        val unitMillis = when (unit) {
            "ms" -> 1L
            "s" -> MILLIS_PER_SECOND
            "m" -> MILLIS_PER_MINUTE
            "h" -> MILLIS_PER_HOUR
            "d" -> MILLIS_PER_DAY
            "w" -> MILLIS_PER_WEEK
            else -> return null
        }
        total = runCatching { Math.addExact(total, Math.multiplyExact(n, unitMillis)) }.getOrNull() ?: return null
    }
    return total
}

public fun shortSpan(millis: Long): String {
    val s = millis / MILLIS_PER_SECOND
    return when {
        s < 60 -> "${maxOf(s, 1)}s"
        s < 3_600 -> "${s / 60}m"
        s < 86_400 -> "${s / 3_600}h"
        else -> "${s / 86_400}d"
    }
}

public fun millisSince(nanos: Long): Long = (System.nanoTime() - nanos) / 1_000_000

public fun seconds(millis: Long): String = "%.1f".format(Locale.ROOT, millis / 1_000.0)

public fun instant(millis: Long?): Instant? = millis?.let(Instant::ofEpochMilli)
