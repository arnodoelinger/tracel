package com.tracel.platform.paper.listener.command

import com.mojang.brigadier.CommandDispatcher
import com.tracel.annotations.Unstable
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.bukkit.command.observeVanilla
import com.tracel.platform.paper.capture.CommandCapture
import com.tracel.platform.paper.listener.TracelListener
import io.papermc.paper.command.brigadier.CommandSourceStack
import org.bukkit.Bukkit

/**
 * How vanilla commands are listened to.
 *
 * There is no [TracelListener] for them and no `Bukkit` event:
 * its command events fire before the line is parsed and never for functions.
 *
 * So the executors themselves are wrapped, and [CommandCapture] runs around each.
 * Called at bootstrap, hence the plugin is looked up per command.
 */
@Unstable
internal fun CommandDispatcher<CommandSourceStack>.listenToCommands() = observeVanilla { command, context, original ->
    val capture = (Bukkit.getPluginManager().getPlugin("Tracel") as? TracelPlugin)?.commandCapture
    capture?.around(command, context, original) ?: original.run(context)
}
