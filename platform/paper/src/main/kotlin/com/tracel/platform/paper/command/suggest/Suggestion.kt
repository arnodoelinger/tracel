package com.tracel.platform.paper.command.suggest

import com.mojang.brigadier.context.StringRange
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.tracel.api.addon.FlagInput
import com.tracel.platform.paper.api.addon.Extensions
import com.tracel.platform.paper.bukkit.names.VANILLA_BLOCK_NAMES
import com.tracel.platform.paper.bukkit.names.VANILLA_ENTITY_NAMES
import com.tracel.platform.paper.bukkit.names.VANILLA_ITEM_NAMES
import com.tracel.platform.paper.command.args.action.ActionArgument
import com.tracel.platform.paper.command.preset.Presets
import com.tracel.platform.paper.integration.worldguard.Regions
import com.tracel.platform.paper.util.text.asMessage
import com.tracel.platform.paper.util.text.tr
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture
import com.mojang.brigadier.suggestion.Suggestion as BrigadierSuggestion

/**
 * One tab entry.
 *
 * - [text] is the whole token
 * - [tail] is offered on its own after the part already typed
 */
internal data class Suggestion(
    val text: String,
    val tooltip: Component? = null,
    val tail: String? = null,
)

/**
 * Names a suggester can offer. Gathered once per tab press.
 */
internal data class SuggestLists(
    val onlinePlayers: List<String> = emptyList(),
    val worldNames: List<String> = emptyList(),
    val actionNames: List<String> = emptyList(),
    val itemNames: List<String> = emptyList(),
    val blockNames: List<String> = emptyList(),
    val entityNames: List<String> = emptyList(),
    val regions: (typed: String) -> List<String> = { emptyList() },
    val presets: List<Pair<String, String>> = emptyList(),
    val addonFlags: List<AddonFlag> = emptyList(),
)

private const val NEAR_REGIONS = 3
private const val MATCHING_REGIONS = 10

/**
 * A flag an addon added, as the tab key sees it.
 */
internal class AddonFlag(
    val name: String,
    val tooltip: Component,
    val suggest: (typed: String) -> List<String>,
)

/**
 * Generates a [SuggestLists] instance containing names of online players, world names, action names,
 * item names, and block names to be used for suggestion purposes.
 */
internal fun liveLists(sender: CommandSender? = null): SuggestLists = SuggestLists(
    onlinePlayers = Bukkit.getOnlinePlayers().map { it.name },
    worldNames = Bukkit.getWorlds().map { it.name },
    actionNames = ActionArgument.NAMES,
    itemNames = VANILLA_ITEM_NAMES,
    blockNames = VANILLA_BLOCK_NAMES,
    entityNames = VANILLA_ENTITY_NAMES,
    regions = { typed -> (sender as? Player)?.let { Regions.nearby(it, typed, if (typed.isEmpty()) NEAR_REGIONS else MATCHING_REGIONS) }.orEmpty() },
    presets = Presets.store?.visibleTo((sender as? Player)?.uniqueId).orEmpty().map { it.name to it.text },
    addonFlags = addonFlags(sender),
)

internal fun addonFlags(sender: CommandSender?): List<AddonFlag> = Extensions.live.flags.values.map { [flag, addon] ->
    val tooltip = flag.description.takeIf { it.isNotBlank() }?.let(Component::text)
        ?: tr("suggest.flag.addon", "addon" to addon)
    AddonFlag(flag.name, tooltip) { typed ->
        val player = sender as? Player
        try {
            flag.suggest(FlagInput(typed, player?.world?.uid, player?.uniqueId))
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * The token under the cursor, and the tokens already finished before it.
 */
internal fun splitTrailing(line: String): Pair<List<String>, String> {
    val lastSpace = line.lastIndexOf(' ')
    if (lastSpace < 0) return emptyList<String>() to line
    val previous = line.substring(0, lastSpace).split(' ').filter { it.isNotBlank() }
    return previous to line.substring(lastSpace + 1)
}

/**
 * Offers [suggestions] for the token being typed.
 * A suggestion with a [Suggestion.tail] is anchored after the prefix, so `100` offers `b` and `c`.
 */
internal fun SuggestionsBuilder.reply(suggestions: List<Suggestion>): CompletableFuture<Suggestions> {
    if (suggestions.isEmpty()) return Suggestions.empty()

    val lastSpace = remaining.lastIndexOf(' ')
    val tokenStart = start + if (lastSpace >= 0) lastSpace + 1 else 0
    val entries = suggestions.map { suggestion ->
        val [offset, insert] = placement(suggestion, tokenStart)
        val range = StringRange.between(offset, input.length)
        val tooltip = suggestion.tooltip
        BrigadierSuggestion(range, insert, tooltip?.asMessage())
    }
    val range = entries.map { it.range }.reduce(StringRange::encompassing)
    val ordered = entries.map { it.expand(input, range) }
    return CompletableFuture.completedFuture(Suggestions(range, ordered))
}

/**
 * Filters and ranks a list of names based on their similarity to the raw input string.
 */
internal fun rank(names: List<String>, raw: String, limit: Int = Int.MAX_VALUE): List<String> {
    val needle = raw.lowercase()
    if (needle.isEmpty()) return names.take(limit)
    return names
        .mapNotNull { name ->
            val lower = name.lowercase()
            val score = when {
                lower == needle -> 0
                lower.startsWith(needle) -> 1
                lower.contains(needle) -> 2
                else -> return@mapNotNull null
            }
            score to name
        }
        .sortedWith(compareBy({ it.first }, { it.second.length }, { it.second }))
        .take(limit)
        .map { it.second }
}

private fun SuggestionsBuilder.placement(suggestion: Suggestion, tokenStart: Int): Pair<Int, String> {
    val tail = suggestion.tail
    if (tail != null && suggestion.text.endsWith(tail)) {
        val at = tokenStart + suggestion.text.length - tail.length
        if (at in tokenStart..input.length) return at to tail
    }
    return tokenStart to suggestion.text
}
