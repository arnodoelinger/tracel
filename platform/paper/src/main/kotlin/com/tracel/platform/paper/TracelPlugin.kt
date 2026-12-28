package com.tracel.platform.paper

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.common.io.messageOrName
import com.tracel.platform.common.command.developerCommand
import com.tracel.platform.common.command.tree.tracelTree
import com.tracel.platform.common.startup.isRefusal
import com.tracel.platform.common.util.runtime.stopping
import com.tracel.platform.common.util.text.Messages
import com.tracel.platform.game.server.ServerLog
import com.tracel.platform.paper.command.PluginDesk
import com.tracel.platform.paper.command.registerCommands
import com.tracel.platform.paper.server.killServer
import com.tracel.platform.paper.server.serverIsStopping
import com.tracel.platform.paper.startup.PaperPlatform
import com.tracel.platform.paper.startup.TracelRuntime
import com.tracel.platform.paper.startup.enableTracel
import com.tracel.platform.paper.vanilla.CommandCapture
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import kotlinx.coroutines.*
import org.bukkit.Bukkit
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import java.util.logging.Level

/**
 * Entry point of `Tracel`.
 */
class TracelPlugin : JavaPlugin() {
    @Volatile
    private var runtime: TracelRuntime? = null

    @Volatile
    private var stoppedOnPurpose: Boolean = false

    private val platform by lazy { PaperPlatform(this) { stoppedOnPurpose } }

    // All there is of the command while a developer has it stopped
    private val stopped by lazy {
        tracelTree(
            branches = listOf(developerCommand(PluginDesk(this, null))),
            version = pluginMeta.version,
            authors = pluginMeta.authors,
        )
    }

    internal val commandCapture: CommandCapture? get() = runtime?.commandCapture

    override fun onEnable() {
        ServerLog.open()
        try {
            open()
        } catch (failure: Throwable) {
            if (failure.isRefusal) {
                logger.severe(failure.message)
                return killServer(this)
            }
            logger.log(Level.SEVERE, "Tracel failed to enable (${failure.messageOrName()}). The server cannot run without a ledger.", failure)
            killServer(this)
            throw failure
        }
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            registerCommands(event.registrar()) { runtime?.commands ?: stopped }
        }
    }

    override fun onDisable() {
        close()
        Messages.unload()
        logger.info("Tracel disabled.")
        if (!stoppedOnPurpose && !serverIsStopping()) {
            logger.severe("Tracel was disabled while the server is still running. The server cannot run without a ledger.")
            killServer(this)
        }
    }

    /**
     * Developer `Tracel` halt.
     */
    @RunsOn(ThreadContext.GLOBAL)
    internal fun halt() {
        check(runtime != null) { "Tracel is already stopped." }
        stoppedOnPurpose = true
        close()
        HandlerList.unregisterAll(this)
        Bukkit.getGlobalRegionScheduler().cancelTasks(this)
        Bukkit.getAsyncScheduler().cancelTasks(this)
        logger.warning("Tracel was correctly stopped by a developer.")
    }

    /**
     * Developer `Tracel` start.
     */
    @RunsOn(ThreadContext.GLOBAL)
    internal fun resume() {
        check(runtime == null) { "Tracel is already running." }
        open()
        stoppedOnPurpose = false
        logger.info("Tracel was started again by a developer.")
    }

    private fun open() {
        val run = enableTracel(this, platform)
        runtime = run
        run.front.start()
    }

    private fun close() {
        val run = runtime ?: return
        // Nothing in front waits for anything, so this is over before the next line
        CoroutineScope(Dispatchers.Unconfined).launch { run.front.stop() }
        stopping(logger, "storage") {
            val clean = run.close(5_000L)
            if (!clean) logger.warning("Stopped waiting for the last writes after 5 s. Shutdown goes on.")
        }
        runtime = null
    }
}
