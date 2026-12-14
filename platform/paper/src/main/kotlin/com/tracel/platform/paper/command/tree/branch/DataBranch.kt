package com.tracel.platform.paper.command.tree.branch

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.tracel.platform.paper.command.brigadier.argument
import com.tracel.platform.paper.command.brigadier.executesCommand
import com.tracel.platform.paper.command.brigadier.literal
import com.tracel.platform.paper.command.brigadier.requiresPermission
import com.tracel.platform.paper.command.permission.Permission
import com.tracel.platform.paper.command.suggest.ExportSuggest
import com.tracel.platform.paper.command.suggest.PurgeSuggest
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.command.tree.tokens
import com.tracel.platform.paper.util.text.tr
import com.tracel.platform.paper.util.text.usage
import io.papermc.paper.command.brigadier.CommandSourceStack

/**
 * `/tracel data`: export, import, migrate, purge.
 */
internal fun LiteralArgumentBuilder<CommandSourceStack>.dataBranch(actions: CommandActions) {
    val export by actions::export
    val import by actions::import
    val coreProtect by actions::coreProtect
    val purge by actions::purge
    val services by actions::services
    literal("data", tr("command.data")) {
        requiresPermission(Permission.DATA)
        executesCommand { ctx -> ctx.source.sender.usage("data") }

        literal("export", tr("command.export")) {
            executesCommand { ctx -> export.confirmExport(ctx.source.sender) }
            literal("#confirm", tr("command.export_confirm")) {
                executesCommand { ctx -> export.executeExport(ctx.source.sender) }
            }
            literal("#stop", tr("command.export_stop")) {
                executesCommand { ctx -> export.stop(ctx.source.sender) }
            }
        }

        literal("import", tr("command.import")) {
            executesCommand { ctx -> ctx.source.sender.usage("data import") }
            literal("#stop", tr("command.import_stop")) {
                executesCommand { ctx -> import.stop(ctx.source.sender) }
            }
            argument("file", StringArgumentType.string()) {
                suggests(ExportSuggest.suggesting(services.exportDirectory))
                executesCommand { ctx ->
                    import.preview(
                        ctx.source.sender,
                        StringArgumentType.getString(ctx, "file")
                    )
                }
                literal("#confirm", tr("command.import_confirm")) {
                    executesCommand { ctx ->
                        val file = StringArgumentType.getString(ctx, "file")
                        import.execute(ctx.source.sender, file)
                    }
                }
            }
        }

        literal("migrate", tr("command.migrate")) {
            executesCommand { ctx -> ctx.source.sender.usage("data migrate") }
            literal("coreprotect", tr("command.migrate_coreprotect")) {
                executesCommand { ctx -> coreProtect.preview(ctx.source.sender) }
                literal("#confirm", tr("command.migrate_coreprotect_confirm")) {
                    executesCommand { ctx -> coreProtect.execute(ctx.source.sender) }
                }
                literal("#stop", tr("command.migrate_coreprotect_stop")) {
                    executesCommand { ctx -> coreProtect.stop(ctx.source.sender) }
                }
            }
        }

        literal("purge", tr("command.purge")) {
            executesCommand { ctx -> purge.execute(ctx.source.sender, emptyList()) }
            argument("filters", StringArgumentType.greedyString()) {
                suggests(PurgeSuggest)
                executesCommand { ctx ->
                    purge.execute(ctx.source.sender, tokens(StringArgumentType.getString(ctx, "filters")))
                }
            }
        }
    }
}
