package com.tracel.platform.paper.integration.worldedit

import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.paper.capture.ShapeCapture
import com.tracel.platform.paper.listener.registerObserved
import org.bukkit.Bukkit
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.util.logging.Level
import java.util.logging.Logger

private val logger = Logger.getLogger("com.tracel.WorldEditSupport")

private val PLUGINS = listOf(WorldEditSupport.FAWE, "WorldEdit")

private const val EXTENT_PACKAGE = "com.tracel.platform.paper"
private const val EXTENT_CLASS = $$"com.tracel.platform.paper.integration.worldedit.worldedithook$loggingextent"

/**
 * Starts logging `WorldEdit` / `FAWE` edits when one of them is on the server.
 *
 * Nothing here touches a `WorldEdit` class: they are only loaded by [WorldEditHook], and only once a
 * `WorldEdit` plugin is known to be enabled, so a server without one never sees a missing class.
 */
internal class WorldEditSupport(
    private val plugin: Plugin,
    private val logging: LoggingSettings,
    private val pending: PendingCaptures,
    private val shape: ShapeCapture,
    private val material: MaterialCapture,
) : Part, Listener {
    @Volatile
    private var hook: AutoCloseable? = null

    val attached: Boolean get() = hook != null

    override fun start() {
        if (!logging.anywhere { (val blocks, val worldEdit) -> blocks && worldEdit }) return
        attach()
        registerObserved(this, plugin)
    }

    override suspend fun stop() = detach()

    @Synchronized
    private fun attach() {
        if (attached) return
        val found = PLUGINS.firstOrNull { Bukkit.getPluginManager().isPluginEnabled(it) } ?: return
        if (found == FAWE) allowExtents()
        try {
            val hook = WorldEditHook(
                plugin = plugin,
                logging = logging,
                pending = pending,
                shape = shape,
                material = material,
            )
            hook.register()
            this.hook = hook
            logger.info("Logging edits made with $found.")
        } catch (failure: Throwable) {
            val why = if (failure is LinkageError) {
                "its API is not the one Tracel was built against (${failure.message})"
            } else {
                failure.toString()
            }
            logger.log(Level.WARNING, "Edits made with $found will not be logged ($why).", failure)
        }
    }

    @Synchronized
    private fun detach() {
        hook?.close()
        hook = null
    }

    private fun allowExtents() {
        try {
            val loader = Bukkit.getPluginManager().getPlugin(FAWE)?.javaClass?.classLoader ?: return
            val settingsClass = Class.forName("com.fastasyncworldedit.core.configuration.Settings", true, loader)
            val extent = settingsClass.getField("EXTENT").get(settingsClass.getMethod("settings").invoke(null))
            val field = extent.javaClass.getField("ALLOWED_PLUGINS")
            val allowed = (field.get(extent) as? List<*>)?.filterIsInstance<String>() ?: emptyList()
            val already = allowed.any { it.isNotBlank() && EXTENT_CLASS.contains(it.lowercase()) }
            if (already) return
            try {
                @Suppress("UNCHECKED_CAST")
                (field.get(extent) as MutableList<String>).add(EXTENT_PACKAGE)
            } catch (_: UnsupportedOperationException) {
                field.set(extent, ArrayList(allowed) + EXTENT_PACKAGE)
            }
        } catch (failure: Throwable) {
            logger.warning(
                "Could not add Tracel to FAWE's extent.allowed-plugins ($failure). Edits FAWE makes block " +
                        "by block are not logged until $EXTENT_PACKAGE is added to extent.allowed-plugins in " +
                        "the FastAsyncWorldEdit configuration."
            )
        }
    }

    companion {
        const val FAWE = "FastAsyncWorldEdit"
    }
}
