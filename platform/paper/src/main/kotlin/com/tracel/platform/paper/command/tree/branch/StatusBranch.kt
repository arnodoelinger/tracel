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
 * `/tracel status`.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.statusBranch(actions: CommandActions) {
    val status by actions::status
    literal("status", tr("command.status")) {
        requiresPermission(Permission.STATUS)
        executesCommand { ctx -> status.execute(ctx.source.sender) }
    }
}
