package com.tracel.platform.paper.command.tree

import com.tracel.platform.paper.command.brigadier.answerSuggestionsFromServer
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.gated
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.tree.branch.*
import com.tracel.platform.paper.services.startup.Developer
import io.papermc.paper.command.brigadier.Commands

/**
 * `Tracel` commands.
 */
object TracelCommand {
    /**
     * Registers all `Tracel` commands.
     */
    internal fun register(registrar: Commands, actions: CommandActions) {
        val root = literal("tracel") {
            requires { actions.plugin.isEnabled }
            executesCommand { ctx -> sendHelp(ctx.source.sender, actions.plugin) }

            // Stopped by a developer: the commands go with it rather than reach for a closed store
            gated({ actions.running }) {
                helpBranch(actions)
                rollbackBranch(actions)
                lookupBranch(actions)
                teleportBranch()
                presetBranch(actions)
                nearBranch(actions)
                playerBranch(actions)
                scrubBranch(actions)
                statusBranch(actions)
                inspectBranch(actions)
                dataBranch(actions)
            }
            if (Developer.enabled) developerBranch(actions)
        }

        registrar.register(root.build(), "Tracel commands.", listOf("tr"))
        registrar.answerSuggestionsFromServer("tracel", "tr")
    }
}
