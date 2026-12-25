package com.tracel.platform.common.util.units

import java.util.*

public const val BYTES_PER_MIB: Long = 1L shl 20
public const val BYTES_PER_GIB: Long = 1L shl 30

public fun Long.toMib(): Double = this / BYTES_PER_MIB.toDouble()

public fun Long.toGib(): Double = this / BYTES_PER_GIB.toDouble()

public fun formatMib(locale: Locale, bytes: Long): String = "%.1f".format(locale, bytes.toMib())

public fun formatCount(locale: Locale, n: Long): String = "%,d".format(locale, n)

public fun parseBytes(value: String): Long? {
    val text = value.trim().lowercase()

    val multiplier = when {
        text.endsWith("kib") || text.endsWith("kb") -> 1L shl 10
        text.endsWith("mib") || text.endsWith("mb") -> 1L shl 20
        text.endsWith("gib") || text.endsWith("gb") -> 1L shl 30
        text.endsWith("b") -> 1L
        else -> 1L
    }

    val number = text
        .removeSuffix("kib")
        .removeSuffix("kb")
        .removeSuffix("mib")
        .removeSuffix("mb")
        .removeSuffix("gib")
        .removeSuffix("gb")
        .removeSuffix("b")
        .trim()
        .toLongOrNull()
        ?: return null

    return number * multiplier
}

public fun formatBytes(locale: Locale, bytes: Long): String =
    if (bytes.toGib() >= 1.0) "%.1f GB".format(locale, bytes.toGib()) else "%.1f MB".format(locale, bytes.toMib())
