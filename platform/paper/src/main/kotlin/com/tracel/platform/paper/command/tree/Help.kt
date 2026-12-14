package com.tracel.platform.paper.command.tree

import com.tracel.platform.paper.command.permission.has
import com.tracel.platform.paper.util.text.newlines
import com.tracel.platform.paper.util.text.say
import com.tracel.platform.paper.util.text.tr
import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.plugin.Plugin

/**
 * Sends the lines of `/tracel help` this sender may use.
 */
internal fun sendHelp(sender: CommandSender, plugin: Plugin) {
    val meta = plugin.pluginMeta
    val lines = mutableListOf(
        tr("help.title", "version" to meta.version),
        tr("help.about", "author" to meta.authors.joinToString(", ")),
        Component.empty(),
    )
    for (topic in HelpTopic.entries) {
        if (sender.has(topic.permission)) lines += tr("help.${topic.key}")
    }
    lines += tr("help.help")
    sender.say(newlines(lines))
}
