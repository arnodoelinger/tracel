package com.tracel.platform.common.command.tree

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
 * The builder would sort them.
 */
public fun SuggestionsBuilder.reply(suggestions: List<Suggestion>): CompletableFuture<Suggestions> {
    if (suggestions.isEmpty()) return Suggestions.empty()
    val word = start + remaining.lastIndexOf(' ') + 1
    val entries = suggestions.map { (text, tooltip, tail) ->
        val insert = tail?.takeIf { text.endsWith(it) && word + text.length - it.length <= input.length } ?: text
        val at = word + text.length - insert.length
        BrigadierSuggestion(StringRange.between(at, input.length), insert, tooltip?.asMessage())
    }
    val range = entries.map { it.range }.reduce(StringRange::encompassing)
    return CompletableFuture.completedFuture(Suggestions(range, entries.map { it.expand(input, range) }))
}

/**
 * Suggestions that start with what is typed.
 */
internal fun List<Suggestion>.starting(typed: String): List<Suggestion> =
    filter { it.text.startsWith(typed, ignoreCase = true) }
