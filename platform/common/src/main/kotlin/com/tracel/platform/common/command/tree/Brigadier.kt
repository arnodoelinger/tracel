package com.tracel.platform.common.command.tree

import com.mojang.brigadier.Command
import com.mojang.brigadier.RedirectModifier
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.LongArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.asMessage
import net.kyori.adventure.text.Component
import java.util.concurrent.CompletableFuture
import java.util.function.Predicate

/**
 * Whether someone is offered a branch, by what they have the right to.
 */
public typealias Check = (may: (Permission) -> Boolean) -> Boolean

/**
 * The command tree [root] describes, for a game whose command source is [S].
 *
 * The game keeps what it is given for as long as it runs, so every node asks [root] again
 * before it answers: a branch that is gone since then is not offered.
 *
 * Some games take only checks of their own making, so [allow] turns ours into one.
 */
public fun <S> brigadier(
    root: () -> Branch,
    caller: (S) -> Caller,
    allow: (Check) -> Predicate<S> = { check -> Predicate { check(caller(it)::may) } },
): LiteralArgumentBuilder<S> =
    Grower(root, caller, allow).grow(root(), emptyList()) as LiteralArgumentBuilder<S>

private class Grower<S>(
    private val root: () -> Branch,
    private val caller: (S) -> Caller,
    private val allow: (Check) -> Predicate<S>,
) {
    fun grow(branch: Branch, path: List<String>): ArgumentBuilder<S, *> {
        fun now(): Branch? = root().at(path)

        val node: ArgumentBuilder<S, *> = if (branch.takes == null) {
            TooltipBuilder<S>(branch.name, branch.tooltip)
        } else {
            val argument = RequiredArgumentBuilder.argument<S, Any>(branch.name, typeOf(branch.takes))
            if (branch.suggest != null) argument.suggests { ctx, builder ->
                builder.reply(now()?.suggest?.invoke(caller(ctx.source), builder.remaining).orEmpty())
            }
            argument
        }
        node.requires(allow { may -> now()?.visible(may) == true })
        if (branch.work != null) node.executes { ctx ->
            Telemetry.command(wordsOf(ctx))
            val typed = ctx.nodes.map { it.node }.filterNot { it is LiteralCommandNode<*> }
                .associate { it.name to ctx.getArgument(it.name, Any::class.java) }
            now()?.work?.invoke(Call(caller(ctx.source), typed))
            Command.SINGLE_SUCCESS
        }
        for (child in branch.children) node.then(grow(child, path + child.name))
        return node
    }

    private fun wordsOf(ctx: CommandContext<S>): String =
        ctx.nodes.map { it.node }.filterIsInstance<LiteralCommandNode<*>>().drop(1)
            .joinToString(" ") { it.literal }
            .ifEmpty { "help" }

    @Suppress("UNCHECKED_CAST")
    private fun typeOf(takes: Takes): ArgumentType<Any> = when (takes) {
        Takes.WORD -> StringArgumentType.word()
        Takes.TEXT -> StringArgumentType.string()
        Takes.THE_REST -> StringArgumentType.greedyString()
        Takes.NUMBER -> IntegerArgumentType.integer()
        Takes.JOB -> LongArgumentType.longArg(1)
    } as ArgumentType<Any>
}

// Brigadier's own literals cannot have a tooltip
private class TooltipBuilder<S>(name: String, private val tooltip: Component?) : LiteralArgumentBuilder<S>(name) {
    override fun getThis(): LiteralArgumentBuilder<S> = this

    override fun build(): LiteralCommandNode<S> {
        val node = TooltipNode(
            name = literal,
            tooltip = tooltip,
            command = command,
            requirement = requirement,
            redirect = redirect,
            modifier = redirectModifier,
            forks = isFork,
        )
        for (child in arguments) node.addChild(child)
        return node
    }
}

private class TooltipNode<S>(
    name: String,
    private val tooltip: Component?,
    command: Command<S>?,
    requirement: Predicate<S>,
    redirect: CommandNode<S>?,
    modifier: RedirectModifier<S>?,
    forks: Boolean,
) : LiteralCommandNode<S>(name, command, requirement, redirect, modifier, forks) {
    override fun listSuggestions(
        context: CommandContext<S>,
        builder: SuggestionsBuilder,
    ): CompletableFuture<Suggestions> = when {
        !canUse(context.source) || !literal.lowercase().startsWith(builder.remainingLowerCase) -> Suggestions.empty()
        tooltip == null -> builder.suggest(literal).buildFuture()
        else -> builder.suggest(literal, tooltip.asMessage()).buildFuture()
    }

    override fun createBuilder(): LiteralArgumentBuilder<S> {
        val copy = TooltipBuilder<S>(literal, tooltip)
        copy.requires(requirement)
        command?.let { copy.executes(it) }
        redirect?.let { copy.forward(it, redirectModifier, isFork) }
        return copy
    }
}
