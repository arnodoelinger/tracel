package com.tracel.platform.fabric.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
//? if >=26.4 {
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.suggestion.Suggestions
//?}
import com.mojang.brigadier.tree.CommandNode
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.ROOTS
//? if >=26.4 {
import com.tracel.platform.common.command.tree.Takes
//?}
import com.tracel.platform.common.command.tree.askingServer
import com.tracel.platform.common.command.tree.brigadier
//? if >=26.4 {
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates
//?}
import net.minecraft.commands.CommandSourceStack
//? if >=26.4 {
import net.minecraft.commands.arguments.IntegerArgument
import net.minecraft.commands.arguments.LongArgument
import net.minecraft.commands.arguments.StringArgument
import net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion
//?}
import java.util.function.Predicate

/**
 * Registers `/tracel` and its short name with the game.
 */
internal fun registerCommands(dispatcher: CommandDispatcher<CommandSourceStack>, tree: () -> Branch) = dispatcher.add(
    brigadier(
        root = tree,
        caller = ::FabricCaller,
        //? if >=26.4 {
        // The game wants to know its checks and arguments since it sends and completes the tree without us
        allow = { check -> PermissionPredicates.custom({ who -> check(who::may) }, false) },
        argument = ::argumentOf,
        completing = false,
        //?}
    ),
)

/**
 * The same commands apart from the game, to complete them ourselves: since 26.4 it drops the tooltips.
 */
internal fun completing(tree: () -> Branch): CommandDispatcher<CommandSourceStack> =
    CommandDispatcher<CommandSourceStack>().apply { add(brigadier(tree, ::FabricCaller)) }

/**
 * What a client is told of our command [node]: to ask us.
 */
@Suppress("UNCHECKED_CAST")
internal fun <S : Any> asking(node: CommandNode<S>): CommandNode<S> = askingServer(
    name = node.name,
    sent = node,
    //? if >=26.4 {
    anything = StringArgument.greedyString(),
    ask = ServerOnlyCustomSuggestion { _, _, _ -> Suggestions.empty() }.toBrigadier(),
    may = PermissionPredicates.custom<CommandSourceStack>({ true }, true) as Predicate<S>,
    //?} else {
    /*may = { true },
    *///?}
)

private fun CommandDispatcher<CommandSourceStack>.add(command: LiteralArgumentBuilder<CommandSourceStack>) {
    val root = register(command)
    for (name in ROOTS.drop(1)) {
        // A redirect would not run the bare command
        val short = LiteralArgumentBuilder.literal<CommandSourceStack>(name).requires(root.requirement).executes(root.command)
        root.children.forEach(short::then)
        register(short)
    }
}

//? if >=26.4 {
private fun argumentOf(takes: Takes): ArgumentType<*> = when (takes) {
    Takes.WORD -> StringArgument.word()
    Takes.TEXT -> StringArgument.string()
    Takes.THE_REST -> StringArgument.greedyString()
    Takes.NUMBER -> IntegerArgument.integer()
    Takes.JOB -> LongArgument.longArg(1)
}
//?}
