package com.tracel.platform.paper.command.suggest

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.tracel.platform.paper.command.suggest.flag.FlagProfile
import com.tracel.platform.paper.command.suggest.flag.FlagSuggest
import io.papermc.paper.command.brigadier.CommandSourceStack
import java.util.concurrent.CompletableFuture

/**
 * Suggestions for the flags of `/tracel rollback`. Taking one back is `/tracel rollback undo`.
 */
internal object RollbackSuggest : SuggestionProvider<CommandSourceStack> {
    /**
     * Suggests a list of completions.
     */
    fun suggest(line: String, lists: SuggestLists): List<Suggestion> {
        val [previous, current] = splitTrailing(line)
        return FlagSuggest.complete(FlagProfile.ROLLBACK, current, previous, lists)
    }

    override fun getSuggestions(
        context: CommandContext<CommandSourceStack>,
        builder: SuggestionsBuilder,
    ): CompletableFuture<Suggestions> = builder.reply(suggest(builder.remaining, liveLists(context.source.sender)))
}
