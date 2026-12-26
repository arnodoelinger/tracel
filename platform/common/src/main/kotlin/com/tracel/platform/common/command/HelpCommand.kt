package com.tracel.platform.common.command

import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.SHOWN
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.newlines
import com.tracel.platform.common.util.text.say
import com.tracel.platform.common.util.text.tr
import net.kyori.adventure.text.Component

/**
 * `/tracel help`: those of [branches] the caller may use.
 */
internal fun helpCommand(branches: List<Branch>, version: String, authors: List<String>): Branch = command("help") {
    run { call ->
        val topics = SHOWN.filter { name -> branches.any { it.name == name && it.visible(call.caller::may) } }
        call.caller.say(
            newlines(
                listOf(
                    tr("help.title", "version" to version),
                    tr("help.about", "author" to authors.joinToString(", ")),
                    Component.empty(),
                ) + (topics + "help").map { tr("help.$it") },
            ),
        )
    }
}
