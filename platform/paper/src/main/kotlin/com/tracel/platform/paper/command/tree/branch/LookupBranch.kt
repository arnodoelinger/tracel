package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.args.lookup.pageOf
import com.tracel.platform.paper.command.brigadier.argument
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.brigadier.requiresPermission
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.presenter.LookupPresenter
import com.tracel.platform.paper.command.suggest.LookupSuggest
import com.tracel.platform.paper.command.tree.*
import com.tracel.platform.paper.util.text.tr
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel lookup`: a search, a page turn, a refresh or an export.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.lookupBranch(actions: CommandActions) {
    val lookup by actions::lookup
    val store by actions::store
    literal("lookup", tr("command.lookup")) {
        requiresPermission(Permission.LOOKUP)
        executesCommand { ctx -> LookupPresenter.usage(ctx.source.sender) }
        argument("flags", StringArgumentType.greedyString()) {
            suggests(LookupSuggest)
            executesCommand { ctx ->
                val tokens = tokens(StringArgumentType.getString(ctx, "flags"))
                if ("#export" in tokens) return@executesCommand lookup.export(ctx.source.sender)
                if ("#refresh" in tokens) return@executesCommand refresh(
                    ctx.source.sender,
                    tokens,
                    store,
                    lookup
                )
                val turned = tokens.singleOrNull()?.takeIf { it.startsWith("p:") || it.startsWith("page:") }
                    ?.substringAfter(':')?.let(::pageOf)
                if (turned != null) lookup.turn(ctx.source.sender, turned)
                else lookup.execute(
                    ctx.source.sender,
                    parsePresetted(ctx.source.sender, tokens, store).rerunnable("lookup", tokens)
                )
            }
        }
    }
}
