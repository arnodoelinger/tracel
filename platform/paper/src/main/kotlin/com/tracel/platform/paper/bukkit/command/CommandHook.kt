package com.tracel.platform.paper.bukkit.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.RedirectModifier
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.tree.CommandNode
import com.tracel.annotations.Unstable
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.server.classes.ServerField
import com.tracel.platform.common.server.classes.ServerMethod
import io.papermc.paper.command.brigadier.CommandSourceStack

private class Blamed(val original: RedirectModifier<CommandSourceStack>) : RedirectModifier<CommandSourceStack> {
    override fun apply(context: CommandContext<CommandSourceStack>): Collection<CommandSourceStack> =
        CommandRun.during(context.source.sender.commandRun()) { original.apply(context) }
}

private val executor = CommandNode::class.java.getDeclaredField("command").apply { isAccessible = true }
private val redirector = CommandNode::class.java.getDeclaredField("modifier").apply { isAccessible = true }

// `execute summon` makes its entity on the way to the next command
private fun CommandNode<CommandSourceStack>.blameRedirects() {
    val original = redirectModifier
    if (original != null && original !is Blamed) redirector.set(this, Blamed(original))
    for (child in children) child.blameRedirects()
}

internal typealias AroundCommand = (VanillaCommand, CommandContext<CommandSourceStack>, Command<CommandSourceStack>) -> Int

/**
 * Puts [around] around every executor of every [VanillaCommand].
 *
 * Everything that runs a command ends up in these: chat, console, `RCON`, command blocks,
 * functions and `execute ... run`.
 */
@Unstable
internal fun CommandDispatcher<CommandSourceStack>.observeVanilla(around: AroundCommand) {
    for (root in executingRoots()) {
        for (command in VanillaCommand.entries) {
            root.getChild(command.literal)?.observe(command, around)
            root.getChild(VANILLA_NAMESPACE + command.literal)?.observe(command, around)
        }
        root.getChild("execute")?.getChild("summon")?.blameRedirects()
    }
}

private class Observed(
    val command: VanillaCommand,
    val original: Command<CommandSourceStack>,
    val around: AroundCommand,
) : Command<CommandSourceStack> {
    override fun run(context: CommandContext<CommandSourceStack>): Int = around(command, context, original)
}

@Suppress("UNCHECKED_CAST")
private fun CommandDispatcher<CommandSourceStack>.executingRoots(): List<CommandNode<CommandSourceStack>> {
    val server = root.call(ServerMethod.GET_DISPATCHER) as CommandDispatcher<CommandSourceStack>
    val copies = server.root.javaClass.declaredFields.firstOrNull { it.name == ServerField.DOWNSTREAM_NODES.id }
        ?.apply { isAccessible = true }
        ?.get(server.root) as List<Any>?
    return listOf<CommandNode<CommandSourceStack>>(server.root) +
            copies.orEmpty().map { it.call(ServerMethod.DOWNSTREAM_NODE) as CommandNode<CommandSourceStack> }
}

private fun Any.call(method: ServerMethod): Any =
    javaClass.getMethod(method.id).apply { isAccessible = true }.invoke(this)

private fun CommandNode<CommandSourceStack>.observe(command: VanillaCommand, around: AroundCommand) {
    val original = this.command
    if (original != null && original !is Observed) executor.set(this, Observed(command, original, around))
    for (child in children) child.observe(command, around)
}
