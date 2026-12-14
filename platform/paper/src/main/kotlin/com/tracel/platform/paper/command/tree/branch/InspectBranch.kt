package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.brigadier.requiresPermission
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.util.text.tr
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel inspect`.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.inspectBranch(actions: CommandActions) {
    val inspect by actions::inspect
    literal("inspect", tr("command.inspect")) {
        requiresPermission(Permission.INSPECT)
        executesCommand { ctx -> inspect.execute(ctx.source.sender) }
    }
}
