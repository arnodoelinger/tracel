package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.command.brigadier.argument
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.brigadier.requiresPermission
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.suggest.LookupSuggest
import com.tracel.platform.paper.command.suggest.PlayerNameSuggest
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.command.tree.parsePresetted
import com.tracel.platform.paper.command.tree.tokens
import com.tracel.platform.paper.util.text.tr
import com.tracel.platform.paper.util.text.usage
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel player`.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.playerBranch(actions: CommandActions) {
    val store by actions::store
    val player by actions::player
    literal("player", tr("command.player")) {
        requiresPermission(Permission.PLAYER)
        executesCommand { ctx -> ctx.source.sender.usage("player") }
        argument("player", StringArgumentType.word()) {
            suggests(PlayerNameSuggest)
            executesCommand { ctx ->
                player.execute(
                    ctx.source.sender,
                    StringArgumentType.getString(ctx, "player"),
                    ParsedLookupArgs()
                )
            }
            argument("flags", StringArgumentType.greedyString()) {
                suggests(LookupSuggest)
                executesCommand { ctx ->
                    val tokens = tokens(StringArgumentType.getString(ctx, "flags"))
                    player.execute(
                        ctx.source.sender,
                        StringArgumentType.getString(ctx, "player"),
                        parsePresetted(ctx.source.sender, tokens, store),
                    )
                }
            }
        }
    }
}
