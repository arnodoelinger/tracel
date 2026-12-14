package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.brigadier.argument
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.brigadier.requiresPermission
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.suggest.LookupSuggest
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.command.tree.runNear
import com.tracel.platform.paper.command.tree.tokens
import com.tracel.platform.paper.util.text.tr
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel near`.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.nearBranch(actions: CommandActions) {
    val lookup by actions::lookup
    val store by actions::store
    literal("near", tr("command.near")) {
        requiresPermission(Permission.NEAR)
        executesCommand { ctx -> runNear(ctx.source.sender, emptyList(), store, lookup) }
        argument("flags", StringArgumentType.greedyString()) {
            suggests(LookupSuggest)
            executesCommand { ctx ->
                val tokens = tokens(StringArgumentType.getString(ctx, "flags"))
                runNear(ctx.source.sender, tokens, store, lookup)
            }
        }
    }
}
