package com.tracel.platform.common.command.tree

import com.mojang.brigadier.Message
import com.mojang.brigadier.context.StringRange
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.tracel.platform.common.util.text.asMessage
import net.kyori.adventure.text.Component
import com.mojang.brigadier.suggestion.Suggestion as BrigadierSuggestion
import java.util.concurrent.CompletableFuture

/**
 * One line of tab completion.
 */
public data class Suggestion(
    val text: String,
    val tooltip: Component? = null,
    val tail: String? = null,
)

/**
 * Answers with [suggestions] in the order they are in.
 *
 * The builder would sort them, and so does the game when
 * subcommands may stand there too: [inOrder] puts them back.
 */
public fun SuggestionsBuilder.reply(suggestions: List<Suggestion>): CompletableFuture<Suggestions> {
    if (suggestions.isEmpty()) return Suggestions.empty()
    val word = start + remaining.lastIndexOf(' ') + 1
    val entries = suggestions.mapIndexed { place, (text, tooltip, tail) ->
        val insert = tail?.takeIf { text.endsWith(it) && word + text.length - it.length <= input.length } ?: text
        val at = word + text.length - insert.length
        Placed(place, StringRange.between(at, input.length), insert, tooltip?.asMessage())
    }
    val range = entries.map { it.range }.reduce(StringRange::encompassing)
    return CompletableFuture.completedFuture(Suggestions(range, entries.map { it.expand(input, range) }))
}

/**
 * Remembers which one it was among ours.
 */
internal class Placed(
    val place: Int,
    range: StringRange,
    text: String,
    tooltip: Message?,
) : BrigadierSuggestion(range, text, tooltip) {
    override fun expand(command: String, range: StringRange): BrigadierSuggestion {
        val wider = super.expand(command, range)
        return if (wider === this) this else Placed(place, range, wider.text, tooltip)
    }
}

/**
 * Suggestions that start with what is typed.
 */
internal fun List<Suggestion>.starting(typed: String): List<Suggestion> =
    filter { it.text.startsWith(typed, ignoreCase = true) }
