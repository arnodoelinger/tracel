package com.tracel.platform.paper.command.suggest.preset

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.tracel.platform.paper.command.preset.Presets
import com.tracel.platform.paper.command.suggest.Suggestion
import com.tracel.platform.paper.command.suggest.reply
import io.papermc.paper.command.brigadier.CommandSourceStack
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture

/**
 * The names of the presets the sender can use, each with what it holds.
 */
internal object PresetNameSuggest : SuggestionProvider<CommandSourceStack> {
    override fun getSuggestions(
        context: CommandContext<CommandSourceStack>,
        builder: SuggestionsBuilder,
    ): CompletableFuture<Suggestions> {
        val owner = (context.source.sender as? Player)?.uniqueId
        val needle = builder.remaining.lowercase()
        val names = Presets.store?.visibleTo(owner).orEmpty()
            .filter { it.name.startsWith(needle) }
            .map { Suggestion(it.name, Component.text(it.text)) }
        return builder.reply(names)
    }
}
