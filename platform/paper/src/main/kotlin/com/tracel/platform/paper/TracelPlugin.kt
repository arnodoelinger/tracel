package com.tracel.platform.paper

import com.tracel.engine.common.io.report
import com.tracel.engine.common.io.Trouble
import com.tracel.platform.game.server.ServerLog
import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.platform.common.command.developerCommand
import com.tracel.platform.common.command.tree.tracelTree
import com.tracel.platform.common.startup.failedToStart
import com.tracel.platform.common.startup.isRefusal
import com.tracel.platform.common.util.runtime.stopping
import com.tracel.platform.common.util.text.Messages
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
            logger.failedToStart(failure)
            killServer(this)
            if (failure.isRefusal) return
            throw failure
        }
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            registerCommands(event.registrar()) { runtime?.commands ?: stopped }
        }
    }

    override fun onDisable() {
        val ran = runtime != null
        close()
        Messages.unload()
        logger.info("Tracel disabled.")
        if (ran && !stoppedOnPurpose && !serverIsStopping()) {
            logger.report(Trouble.TRACEL_DIED, "it was disabled while the server was running, and the server cannot run without a ledger.")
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
