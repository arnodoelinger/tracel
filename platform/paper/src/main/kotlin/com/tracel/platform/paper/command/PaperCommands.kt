package com.tracel.platform.paper.command

import com.destroystokyo.paper.event.brigadier.AsyncPlayerSendCommandsEvent
import com.destroystokyo.paper.event.brigadier.AsyncPlayerSendSuggestionsEvent
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.tree.ArgumentCommandNode
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.RootCommandNode
import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.ROOTS
import com.tracel.platform.common.command.tree.askingServer
import com.tracel.platform.common.command.tree.brigadier
import com.tracel.platform.common.command.tree.explained
import com.tracel.platform.common.command.tree.inOrder
import com.tracel.platform.common.command.tree.lacking
import com.tracel.platform.common.util.text.send
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerCommandPreprocessEvent

private const val FLAGS = "flags"

/**
 * Keeps the subcommands in our order, and tells a player without the permission just that:
 * to the game a command they may not use does not exist.
 */
internal class CommandRules(private val tree: () -> Branch) : Listener {
    @Observes(priority = Priority.NORMAL, ignoreCancelled = false)
    fun onSuggestions(event: AsyncPlayerSendSuggestionsEvent) {
        event.suggestions = tree().explained(event.buffer, inOrder(event.buffer, event.suggestions))
    }

    @Suppress("UnstableApiUsage")
    @Observes(priority = Priority.NORMAL, ignoreCancelled = false)
    fun onTree(event: AsyncPlayerSendCommandsEvent<*>) = event.commandNode.askUs()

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
internal fun registerCommands(registrar: Commands, tree: () -> Branch) {
    val root = brigadier<CommandSourceStack>(tree, { PaperCaller(it.sender) })
    registrar.register(root.build(), "Tracel commands.", ROOTS.drop(1))
}

private fun <S> RootCommandNode<S>.askUs() {
    for (name in ROOTS) {
        val sent = getChild(name) ?: continue
        val flags = sent.flags() ?: continue
        children.remove(sent)
        @Suppress("UNCHECKED_CAST")
        addChild(
            askingServer(
                name = name,
                sent = sent,
                anything = flags.type as ArgumentType<String>,
                ask = flags.customSuggestions,
                may = flags.requirement,
            ),
        )
    }
}

private fun <S> CommandNode<S>.flags(): ArgumentCommandNode<S, *>? =
    getChild(FLAGS) as? ArgumentCommandNode<S, *> ?: children.firstNotNullOfOrNull { it.flags() }
