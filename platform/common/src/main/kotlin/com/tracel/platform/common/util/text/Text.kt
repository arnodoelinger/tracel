package com.tracel.platform.common.util.text

import com.mojang.brigadier.Message
import com.tracel.engine.common.io.messageOrName
import com.tracel.platform.common.monitoring.Telemetry
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.ComponentLike
import net.kyori.adventure.text.JoinConfiguration
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.minimessage.translation.Argument
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.translation.GlobalTranslator
import java.util.*
import kotlin.math.abs

public fun tr(key: String, vararg args: Pair<String, Any?>): Component =
    Component.translatable(Messages.PREFIX + key, args.map { [name, value] -> argument(name, value) })

public fun lower(key: String): Component = Component.translatable(LowerCase.PREFIX + key)

public fun Audience.send(key: String, vararg args: Pair<String, Any?>): Unit = say(tr(key, *args))

public fun Audience.say(line: ComponentLike): Unit =
    sendMessage(Component.text().append(tr("prefix")).append(Component.text().color(NamedTextColor.WHITE).append(line)))

public fun Audience.needed(info: Component, hint: Component, buttons: Component? = null): Unit = say(
    newlines(
        listOfNotNull(
            tr("common.needed.title"),
            Component.empty(),
            tr("common.label.info", "info" to info),
            tr("common.label.hint", "hint" to hint),
            buttons?.let { Component.empty() },
            buttons,
        ),
    ),
)

public fun confirmHint(): Component = tr("common.needed.run", "command" to "#confirm")

public fun confirmFooter(command: String, backup: Boolean = true): Component {
    val go = tr("common.button.continue").clickEvent(ClickEvent.suggestCommand("$command #confirm"))
        .hoverEvent(HoverEvent.showText(tr("common.button.continue_hover")))
    val buttons = if (!backup) go else {
        val first = tr("common.button.backup").clickEvent(ClickEvent.suggestCommand("/tracel data export"))
            .hoverEvent(HoverEvent.showText(tr("common.button.backup_hover")))
        go.append(Component.space()).append(first)
    }
    return newlines(tr("common.next.confirm"), Component.empty(), buttons)
}

public fun Audience.usage(command: String): Unit = send("common.usage", "command" to command)

public fun List<ComponentLike>.joined(separator: String = ", "): Component =
    Component.join(JoinConfiguration.separator(Component.text(separator)), this)

public fun newlines(parts: Iterable<ComponentLike>): Component = Component.join(JoinConfiguration.newlines(), parts)

public fun newlines(vararg parts: ComponentLike): Component = Component.join(JoinConfiguration.newlines(), *parts)

public fun Component.plainEnglish(): String = plain(Locale.ENGLISH)

public fun Component.plain(locale: Locale): String =
    PlainTextComponentSerializer.plainText().serialize(GlobalTranslator.render(this, locale))

public fun String.titleWords(vararg separators: Char): String =
    split(*separators).filter(String::isNotEmpty).joinToString(" ") { word -> word.replaceFirstChar(Char::uppercase) }

public fun agoText(millis: Long): Component {
    val seconds = (millis / 1000).coerceAtLeast(0)
    val [unit, n] = when {
        seconds < 60 -> "s" to seconds
        seconds < 3_600 -> "m" to seconds / 60
        seconds < 86_400 -> "h" to seconds / 3_600
        seconds < 31_536_000 -> "d" to seconds / 86_400
        else -> "y" to seconds / 31_536_000
    }
    return tr("lookup.ago.$unit", "n" to "%02d".format(Locale.ROOT, n))
}

public fun Component.asMessage(): Message = Messages.tooltip(this)

public fun Audience.failed(title: String, reason: Component, hint: Component): Unit = say(
    newlines(
        tr(title),
        Component.empty(),
        tr("common.label.reason", "reason" to reason),
        tr("common.label.hint", "hint" to hint),
    )
)

public fun info(text: Component): Component = tr("common.label.info", "info" to text)

public fun tryHint(text: Component): Component = tr("common.label.hint", "hint" to text)

public fun List<Component>.asReason(): Component = joined()

public fun unexpected(failure: Throwable): String {
    Telemetry.error(failure)
    return said(failure.messageOrName())
}

public fun said(message: String): String {
    val said = message.trimEnd('.', ' ')
    return if (said.length > 1 && said[1].isUpperCase()) said else said.replaceFirstChar(Char::lowercase)
}

public fun pluralForm(n: Long, forms: Int): Int {
    val abs = abs(n)
    return when (forms) {
        3 -> when {
            abs % 10 == 1L && abs % 100 != 11L -> 0
            abs % 10 in 2..4 && abs % 100 !in 12..14 -> 1
            else -> 2
        }

        else -> if (abs == 1L) 0 else minOf(1, forms - 1)
    }
}

public fun List<Component>.listed(): Component = Component.join(
    JoinConfiguration.builder()
        .separator(Component.text(", "))
        .lastSeparator(tr("rollback.join.and"))
        .lastSeparatorIfSerial(tr("rollback.join.serial_and"))
        .build(),
    this,
)

private fun argument(name: String, value: Any?): ComponentLike = when (value) {
    is ComponentLike -> Argument.component(name, value)
    is Number -> Argument.tagResolver(plural(name, value))
    is Boolean -> Argument.bool(name, value)
    else -> Argument.string(name, if (name == "reason") value.toString().trimEnd('.', ' ') else value.toString())
}

private fun plural(name: String, value: Number): TagResolver = TagResolver.resolver(name) { args, _ ->
    val forms = generateSequence { if (args.hasNext()) args.pop().value() else null }.toList()
    Tag.inserting(
        Component.text(
            if (forms.isEmpty()) value.toString() else forms[pluralForm(
                value.toLong(),
                forms.size
            )]
        )
    )
}
