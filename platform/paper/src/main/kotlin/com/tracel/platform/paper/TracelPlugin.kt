package com.tracel.platform.paper

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.store.ImportInterrupted
import com.tracel.engine.store.StoreFormatException
import com.tracel.platform.common.failure.failed
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.paper.api.TracelBackend
import com.tracel.platform.paper.bukkit.item.PendingItemForms
import com.tracel.platform.paper.bukkit.server.killServer
import com.tracel.platform.paper.bukkit.server.serverIsStopping
import com.tracel.platform.paper.command.tree.CommandActions
import com.tracel.platform.paper.command.tree.TracelCommand
import com.tracel.platform.paper.services.TracelServices
import com.tracel.platform.paper.services.monitoring.CriticalDiskSpace
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.services.monitoring.TracelMetrics
import com.tracel.platform.paper.services.startup.DeveloperFlagMissing
import com.tracel.platform.paper.services.startup.TracelRuntime
import com.tracel.platform.paper.services.startup.enableTracel
import com.tracel.platform.paper.util.runtime.stopping
import com.tracel.platform.paper.util.text.Messages
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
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
    private var api: TracelBackend? = null

    @Volatile
    private var stoppedOnPurpose: Boolean = false

    internal val services: TracelServices? get() = runtime?.services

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
        val enabled = enableTracel(this)
        runtime = enabled
        api = TracelBackend(this, enabled.services).also { it.open() }
    }

    private fun close() {
        stopping(logger, "addons") { api?.close() }
        api = null
        stopping(logger, "metrics") { TracelMetrics.stop() }
        val run = runtime
        stopping(logger, "scrubs") { run?.services?.scrubs?.dropAll() }
        stopping(logger, "storage") {
            val live = run ?: return@stopping
            val clean = live.store.closeAfter(5_000L) {
                stopping(logger, "the WorldEdit hook") { live.services.worldEdit?.close() }
                stopping(logger, "the LuckPerms hook") { live.services.luckPerms?.close() }
                stopping(logger, "the last captures") { live.lastCaptures() }
                live.drain.cancel()
                live.entityDrain.cancel()
                live.formDrain.cancel()
                live.releaseDrain.cancel()
                live.services.scope.coroutineContext[Job]?.let {
                    it.cancel()
                    it.join()
                }
            }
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

    /**
     * Item form writer.
     */
    internal suspend fun writeItemForms(services: TracelServices) {
        val batch = PendingItemForms.drain()
        if (batch.isEmpty()) return
        try {
            services.storage.itemForms.putAll(batch)
        } catch (failure: Throwable) {
            PendingItemForms.requeue(batch)
            throw failure
        }
    }
}
