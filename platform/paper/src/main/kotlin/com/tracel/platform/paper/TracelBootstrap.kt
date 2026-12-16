package com.tracel.platform.paper

import com.tracel.annotations.Unstable
import com.tracel.platform.paper.listener.command.listenToCommands
import io.papermc.paper.plugin.bootstrap.BootstrapContext
import io.papermc.paper.plugin.bootstrap.PluginBootstrap
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents

/**
 * Hooks vanilla commands.
 *
 * Has to be this early, because datapack functions keep whatever executor
 * a command had when they were parsed, and that is before the plugin is enabled.
 */
@Suppress("UNUSED", "UnstableApiUsage") // Used in paper-plugin.yml
@Unstable
class TracelBootstrap : PluginBootstrap {
    override fun bootstrap(context: BootstrapContext) {
        context.lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            event.registrar().dispatcher.listenToCommands()
        }
    }
}
