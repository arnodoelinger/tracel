package com.tracel.platform.paper.command.action

import com.tracel.api.result.Res
import com.tracel.platform.paper.api.CommandApi
import com.tracel.platform.paper.command.action.support.describe
import com.tracel.platform.paper.command.presenter.StatusPresenter
import com.tracel.platform.paper.services.maintenance.isDevelopmentBuild
import com.tracel.platform.paper.util.text.failed
import com.tracel.platform.paper.util.text.say
import com.tracel.platform.paper.util.text.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.plugin.Plugin

/**
 * `/tracel status`: how the plugin is doing, on one screen.
 */
class StatusAction internal constructor(
    private val plugin: Plugin,
    private val scope: CoroutineScope,
    private val api: CommandApi,
) {
    /**
     * Reads the status, then says it. A late capture queue is waited out for a few seconds so it can be measured.
     */
    fun execute(sender: CommandSender) {
        scope.launch {
            when (val status = api.admin.status()) {
                is Res.Ok -> sender.say(
                    StatusPresenter.render(status.value, isDevelopmentBuild(plugin.pluginMeta.version)),
                )
                is Res.Err -> sender.failed(
                    "status.failed", Component.text(status.error.describe()), tr("common.hint.unknown"),
                )
            }
        }
    }
}
