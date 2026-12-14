package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.gated
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.brigadier.requiresPermission
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.util.text.tr
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel developer`: only in developer mode.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.developerBranch(actions: CommandActions) {
    val developer by actions::developer
    val switch = actions.switch
    literal("developer", tr("command.developer")) {
        requiresPermission(Permission.DEVELOPER)

        gated({ actions.running }) {
            literal("press", tr("command.developer_press")) {
                executesCommand { ctx -> developer.press(ctx.source.sender) }
            }
            literal("compact", tr("command.developer_compact")) {
                executesCommand { ctx -> developer.compact(ctx.source.sender) }
            }
            literal("settle", tr("command.developer_settle")) {
                executesCommand { ctx -> developer.settle(ctx.source.sender) }
            }
            literal("stop", tr("command.developer_stop")) {
                executesCommand { ctx -> switch.stop(ctx.source.sender) }
            }
        }
        gated({ !actions.running }) {
            literal("start", tr("command.developer_start")) {
                executesCommand { ctx -> switch.start(ctx.source.sender) }
            }
        }
    }
}
