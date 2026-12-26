package com.tracel.platform.fabric.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.StringReader
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.tree.RootCommandNode
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.ROOTS
import com.tracel.platform.common.command.tree.inOrder
import com.tracel.platform.common.command.tree.lacking
import com.tracel.platform.common.util.text.send
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.key.Key
import net.kyori.adventure.nbt.api.BinaryTagHolder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.minecraft.commands.CommandSourceStack
import net.minecraft.nbt.Tag
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import java.util.*
import java.util.concurrent.CompletableFuture

private const val NOTHING = "tracel:nothing"

/**
 * [text] that runs [click] for every player who clicks it.
 *
 * There is one such text, so it is known by its name.
 */
internal fun clickable(text: Component, click: (UUID, Audience) -> Unit): Component {
    CommandWatch.onClick(click)
    return text.clickEvent(ClickEvent.custom(Key.key(NOTHING), BinaryTagHolder.binaryTagHolder("{}")))
}

/**
 * Where the mixins report what clients do with commands.
 */
internal object CommandWatch {
    @Volatile
    private var tree: (() -> Branch)? = null

    @Volatile
    private var completing: CommandDispatcher<CommandSourceStack>? = null

    @Volatile
    var all: CommandDispatcher<CommandSourceStack>? = null; private set

    @Volatile
    private var click: ((UUID, Audience) -> Unit)? = null

    /**
     * From here on `/tracel` is [commands].
     */
    fun watch(commands: () -> Branch) {
        completing = completing(commands)
        tree = commands
    }

    /**
     * The game has made its [commands], as it does with every reload.
     */
    fun made(commands: CommandDispatcher<CommandSourceStack>) {
        all = commands
    }

    /**
     * From here on a click on our text runs [work].
     */
    fun onClick(work: (UUID, Audience) -> Unit) {
        click = work
    }

    /**
     * The commands of a client, [root], with ours as something to ask us about.
     */
    @JvmStatic
    fun <S : Any> sent(root: RootCommandNode<S>): RootCommandNode<S> {
        val out = RootCommandNode<S>()
        for (node in root.children) out.addChild(if (node.name in ROOTS) asking(node) else node)
        return out
    }

    /**
     * What to answer [player] who typed [command], where the game found [suggestions].
     */
    @JvmStatic
    fun suggested(player: ServerPlayer, command: String, suggestions: Suggestions): CompletableFuture<Suggestions> {
        val ours = completing?.takeIf { command.removePrefix("/").substringBefore(' ') in ROOTS && ' ' in command }
            ?: return CompletableFuture.completedFuture(suggestions)
        val reader = StringReader(command)
        if (reader.canRead() && reader.peek() == '/') reader.skip()
        return ours.getCompletionSuggestions(ours.parse(reader, player.createCommandSourceStack()))
            .thenApply { inOrder(command, it).shownTo(player) }
    }

    /**
     * Whether [player] may not run [command], and was told so: to the game a command
     * they may not use does not exist.
     */
    @JvmStatic
    fun refused(player: ServerPlayer, command: String): Boolean {
        val caller = FabricCaller(player.createCommandSourceStack())
        if (tree?.invoke()?.lacking(command, caller) == null) return false
        caller.audience().send("common.no_permission")
        return true
    }

    /**
     * [player] clicked a text or a button that carries [id], which sent [answers].
     */
    @JvmStatic
    fun clicked(player: ServerPlayer, id: Identifier, answers: Tag?) {
        if (id.toString() == NOTHING) click?.invoke(player.uuid, PlayerScreen(player))
        if (id == SetupDialogs.ID) SetupDialogs.clicked(player, answers)
    }
}
