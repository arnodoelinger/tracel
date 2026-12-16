package com.tracel.platform.paper.command.suggest.flag

import com.tracel.platform.paper.command.suggest.quantity.*
import com.tracel.platform.paper.util.text.joined
import com.tracel.platform.paper.util.text.tr
import com.tracel.platform.paper.util.units.MILLIS_PER_DAY
import com.tracel.platform.paper.util.units.MILLIS_PER_HOUR
import com.tracel.platform.paper.util.units.MILLIS_PER_MINUTE
import com.tracel.platform.paper.util.units.MILLIS_PER_SECOND
import com.tracel.platform.paper.util.units.MILLIS_PER_WEEK
import com.tracel.platform.paper.util.units.parseDuration
import net.kyori.adventure.text.Component

internal val TIME_PRESETS = listOf("10s", "30s", "1m", "5m", "10m", "30m", "1h", "3h", "6h", "12h", "1d", "3d", "7d")

internal val NAMED_DAYS = listOf(
    "today" to tr("suggest.today"),
    "yesterday" to tr("suggest.yesterday"),
    "forever" to tr("suggest.forever"),
)

internal val SCOPE_PRESETS = listOf("4b", "8b", "16b", "32b", "64b", "128b", "1c", "2c", "4c", "8c")

internal val WINDOW_UNITS = listOf(
    QuantityUnit("s") { past(it, "second") },
    QuantityUnit("m") { past(it, "minute") },
    QuantityUnit("h") { past(it, "hour") },
    QuantityUnit("d") { past(it, "day") },
    QuantityUnit("w") { past(it, "week") },
)

internal val POINT_UNITS = listOf(
    QuantityUnit("s") { ago(it, "second") },
    QuantityUnit("m") { ago(it, "minute") },
    QuantityUnit("h") { ago(it, "hour") },
    QuantityUnit("d") { ago(it, "day") },
    QuantityUnit("w") { ago(it, "week") },
)

internal val SCOPE_UNITS = listOf(
    QuantityUnit("b") { around(it, "block") },
    QuantityUnit("c") { around(it, "chunk") },
)

private val SPAN_PARTS = listOf(
    MILLIS_PER_WEEK to "week",
    MILLIS_PER_DAY to "day",
    MILLIS_PER_HOUR to "hour",
    MILLIS_PER_MINUTE to "minute",
    MILLIS_PER_SECOND to "second",
)

internal fun spanOf(text: String): Component? {
    var left = parseDuration(text) ?: return null
    val parts = ArrayList<Component>()
    for ([millis, noun] in SPAN_PARTS) {
        val n = left / millis
        left %= millis
        if (n > 0) parts += span(n, noun)
    }
    return if (parts.isEmpty()) null else parts.joined(" ")
}

private val ACTION_TIPS = mapOf(
    "block" to "block",
    "+block" to "place",
    "place" to "place",
    "-block" to "break",
    "break" to "break",
    "sign" to "sign",
    "entity" to "entity",
    "+entity" to "spawn",
    "-entity" to "kill",
    "kill" to "kill",
    "container" to "container",
    "item" to "container",
    "inventory" to "container",
    "craft" to "craft",
    "explosion" to "explosion",
    "click" to "click",
    "chat" to "chat",
    "command" to "command",
    "session" to "session",
    "+session" to "join",
    "join" to "join",
    "-session" to "quit",
    "quit" to "quit",
    "death" to "death",
)

internal fun actionTip(name: String): Component =
    ACTION_TIPS[name]?.let { tr("suggest.action.$it") } ?: Component.text(name)

internal val WHERE_WORDS = listOf(
    "block" to tr("suggest.scope_block"),
    "chunk" to tr("suggest.scope_chunk"),
    "server" to tr("suggest.scope_server"),
)
