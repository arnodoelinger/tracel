package com.tracel.platform.paper

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.store.admin.ImportInterrupted
import com.tracel.engine.store.admin.StoreFormatException
import com.tracel.platform.common.command.tree.tracelTree
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.Messages
import com.tracel.platform.paper.bukkit.server.killServer
import com.tracel.platform.paper.bukkit.server.serverIsStopping
import com.tracel.platform.paper.capture.CommandCapture
import com.tracel.platform.common.command.developerCommand
import com.tracel.platform.paper.features.developer.PluginDesk
import com.tracel.platform.paper.command.registerCommands
import com.tracel.platform.paper.services.CriticalDiskSpace
import com.tracel.platform.paper.startup.DeveloperFlagMissing
import com.tracel.platform.paper.startup.TracelRuntime
import com.tracel.platform.paper.startup.enableTracel
import com.tracel.platform.paper.util.runtime.stopping
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.Bukkit
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import java.util.logging.Level
import kotlinx.coroutines.*

/**
 * Entry point of `Tracel`.
 */
class TracelPlugin : JavaPlugin() {
    @Volatile
    private var runtime: TracelRuntime? = null

    @Volatile
    private var stoppedOnPurpose: Boolean = false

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
        try {
            open()
        } catch (failure: Throwable) {
            if (failure is CriticalDiskSpace || failure is StoreFormatException || failure is ImportInterrupted || failure is DeveloperFlagMissing) logger.severe(
                failure.message
            )
            else logger.log(Level.SEVERE, "Tracel failed to enable (${failure.messageOrName()}). The server cannot run without a ledger.", failure)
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

    /**
     * Capture failure.
     */
    internal fun captureFailures() = CoroutineExceptionHandler { _, failure ->
        Telemetry.error(failure)
        logger.failed("Background task failed", failure)
    }

    /**
     * If capture dies, kill the server.
     */
    internal fun haltIfCaptureDies(job: Job, what: String) {
        job.invokeOnCompletion { failure ->
            if (!isEnabled || stoppedOnPurpose || serverIsStopping()) return@invokeOnCompletion
            if (failure == null) return@invokeOnCompletion
            logger.log(Level.SEVERE, "Tracel's $what died (${failure.messageOrName()}). The server cannot run without a ledger.", failure)
            killServer(this)
        }
    }

    private fun open() {
        val run = enableTracel(this)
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
