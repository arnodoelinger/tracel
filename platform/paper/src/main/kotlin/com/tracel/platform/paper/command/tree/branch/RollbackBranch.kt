package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.arguments.LongArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.action.UndoAction
import com.tracel.platform.paper.command.brigadier.argument
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.brigadier.requiresPermission
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.presenter.RollbackPresenter
import com.tracel.platform.paper.command.suggest.RollbackSuggest
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.command.tree.parsePresetted
import com.tracel.platform.paper.command.tree.tokens
import com.tracel.platform.paper.util.text.tr
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel rollback` and `/tracel rollback undo`.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.rollbackBranch(actions: CommandActions) {
    val rollback by actions::rollback
    val undo by actions::undo
    val store by actions::store
    literal("rollback", tr("command.rollback")) {
        requiresPermission(Permission.ROLLBACK)
        executesCommand { ctx -> RollbackPresenter.usage(ctx.source.sender) }
        argument("flags", StringArgumentType.greedyString()) {
            suggests(RollbackSuggest)
            executesCommand { ctx ->
                val tokens = tokens(StringArgumentType.getString(ctx, "flags"))
                rollback.execute(ctx.source.sender, parsePresetted(ctx.source.sender, tokens, store))
            }
        }

        literal("undo", tr("command.undo")) {
            takeBack(undo)
        }
    }
}

private fun LiteralArgumentBuilder<CommandSourceStack>.takeBack(action: UndoAction) {
    executesCommand { ctx -> action.execute(ctx.source.sender) }
    literal("#confirm", tr("command.undo_confirm")) {
        executesCommand { ctx -> action.execute(ctx.source.sender, confirmed = true) }
    }
    argument("job", LongArgumentType.longArg(1)) {
        executesCommand { ctx -> action.execute(ctx.source.sender, job = LongArgumentType.getLong(ctx, "job")) }
        literal("#confirm", tr("command.undo_confirm")) {
            executesCommand { ctx ->
                action.execute(ctx.source.sender, confirmed = true, job = LongArgumentType.getLong(ctx, "job"))
            }
        }
    }
}
