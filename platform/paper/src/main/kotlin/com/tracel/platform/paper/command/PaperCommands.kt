package com.tracel.platform.paper.command

import com.destroystokyo.paper.event.brigadier.AsyncPlayerSendSuggestionsEvent
import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.tree.CommandNode
import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.ROOTS
import com.tracel.platform.common.command.tree.brigadier
import com.tracel.platform.common.command.tree.inOrder
import com.tracel.platform.common.command.tree.lacking
import com.tracel.platform.common.util.text.send
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerCommandPreprocessEvent

/**
 * Keeps the subcommands in our order, and tells a player without the permission just that:
 * to the game a command they may not use does not exist.
 */
internal class CommandRules(private val tree: () -> Branch) : Listener {
    @Observes(priority = Priority.NORMAL, ignoreCancelled = false)
    fun onSuggestions(event: AsyncPlayerSendSuggestionsEvent) {
        event.suggestions = inOrder(event.buffer, event.suggestions)
    }

    @Observes(priority = Priority.LOWEST, ignoreCancelled = false)
    fun onCommand(event: PlayerCommandPreprocessEvent) {
        if (tree().lacking(event.message, PaperCaller(event.player)) == null) return
        event.isCancelled = true
        event.player.send("common.no_permission")
    }
}

/**
 * Registers `/tracel`. What it can do is asked of [tree] every time.
 */
@Suppress("UnstableApiUsage")
internal fun registerCommands(registrar: Commands, tree: () -> Branch) {
    val root = brigadier<CommandSourceStack>(tree, { PaperCaller(it.sender) })
    registrar.register(root.build(), "Tracel commands.", ROOTS.drop(1))
    registrar.answerSuggestionsFromServer(ROOTS)
}

// Makes the client ask the server for completions, or it would drop our tooltips
@Suppress("UNCHECKED_CAST", "UnstableApiUsage")
private fun Commands.answerSuggestionsFromServer(roots: List<String>) {
    val clientField = CommandNode::class.java.getField("clientNode")
    val copyField = CommandNode::class.java.getField("unwrappedCached")
    for (name in roots) {
        val api = dispatcher.root.getChild(name) ?: continue
        val sent = (copyField.get(api) as? CommandNode<Any>) ?: (api as CommandNode<Any>)
        val mirror = LiteralArgumentBuilder.literal<Any>(name).apply {
            sent.command?.let { executes(it) }
            requires(sent.requirement)
            then(
                RequiredArgumentBuilder.argument<Any, String>("command", StringArgumentType.greedyString())
                    .executes { Command.SINGLE_SUCCESS }
                    .suggests { _, _ -> Suggestions.empty() },
            )
        }.build()
        clientField.set(sent, mirror)
    }
}
