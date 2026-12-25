package com.tracel.platform.common.util.text

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent

/**
 * An answer of several lines under [title].
 */
public fun Audience.card(title: Component, vararg lines: Component?): Unit =
    say(newlines(listOf(title, Component.empty()) + lines.filterNotNull()))

/**
 * A word to click on. The text under it is `<key>_hover`.
 */
public fun button(key: String, click: ClickEvent, vararg args: Pair<String, Any?>): Component =
    tr(key).clickEvent(click).hoverEvent(HoverEvent.showText(tr("${key}_hover", *args)))

/**
 * Says which flags of [command] are wrong.
 */
public fun Audience.badFlags(title: String, reasons: Component, command: String): Unit =
    failed(title, reasons, tr("common.hint.fix_flags", "command" to command))

/**
 * A card whose title is the text of [title].
 */
internal fun Audience.card(title: String, vararg lines: Component?): Unit = card(tr(title), *lines)
