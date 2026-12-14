package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.command.tree.sendHelp
import com.tracel.platform.paper.util.text.tr
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel help`.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.helpBranch(actions: CommandActions) {
    literal("help", tr("command.help")) {
        executesCommand { ctx -> sendHelp(ctx.source.sender, actions.plugin) }
    }
}
