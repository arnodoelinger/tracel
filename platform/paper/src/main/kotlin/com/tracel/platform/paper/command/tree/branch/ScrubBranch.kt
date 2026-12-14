package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.brigadier.argument
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.brigadier.requiresPermission
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.suggest.RollbackSuggest
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.command.tree.parsePresetted
import com.tracel.platform.paper.command.tree.tokens
import com.tracel.platform.paper.util.text.tr
import com.tracel.platform.paper.util.text.usage
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel scrub` and `/tracel scrub stop`.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.scrubBranch(actions: CommandActions) {
    val scrub by actions::scrub
    val store by actions::store
    literal("scrub", tr("command.scrub")) {
        requiresPermission(Permission.LOOKUP)
        executesCommand { ctx -> ctx.source.sender.usage("scrub") }
        literal("stop", tr("command.scrub_stop")) {
            executesCommand { ctx -> scrub.stop(ctx.source.sender) }
        }
        argument("flags", StringArgumentType.greedyString()) {
            suggests(RollbackSuggest)
            executesCommand { ctx ->
                val tokens = tokens(StringArgumentType.getString(ctx, "flags"))
                scrub.execute(ctx.source.sender, parsePresetted(ctx.source.sender, tokens, store))
            }
        }
    }
}
