package com.tracel.platform.paper

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.store.admin.ImportInterrupted
import com.tracel.engine.store.admin.StoreFormatException
import com.tracel.platform.common.failure.failed
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.paper.bukkit.server.killServer
import com.tracel.platform.paper.bukkit.server.serverIsStopping
import com.tracel.platform.paper.capture.CommandCapture
import com.tracel.platform.paper.command.tree.ActionSet
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.command.tree.TracelCommand
import com.tracel.platform.paper.services.monitoring.CriticalDiskSpace
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.services.startup.DeveloperFlagMissing
import com.tracel.platform.paper.services.startup.TracelRuntime
import com.tracel.platform.paper.services.startup.enableTracel
import com.tracel.platform.paper.util.runtime.stopping
import com.tracel.platform.paper.util.text.Messages
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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

    internal val actions: ActionSet? get() = runtime?.actions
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
        val commands = CommandActions(this)
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            TracelCommand.register(event.registrar(), commands)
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
        val run = enableTracel(this)
        runtime = run
        run.front.start()
    }

    private fun close() {
        val run = runtime ?: return
        // Nothing in front waits for anything, so this is over before the next line
        CoroutineScope(Dispatchers.Unconfined).launch { run.front.stop() }
        stopping(logger, "storage") {
            val clean = run.store.closeAfter(5_000L) { run.back.stop() }
            if (!clean) logger.warning("Stopped waiting for the last writes after 5 s. Shutdown goes on.")
        }
        runtime = null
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
}
