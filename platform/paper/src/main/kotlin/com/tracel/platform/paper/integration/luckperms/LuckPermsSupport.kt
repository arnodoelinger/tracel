package com.tracel.platform.paper.integration.luckperms

import com.tracel.engine.common.io.failed
import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.paper.listener.registerObserved
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import java.util.logging.Logger

private val logger = Logger.getLogger("com.tracel.LuckPermsSupport")

private const val LUCKPERMS = "LuckPerms"

/**
 * Hooks into `LuckPerms` when it is on the server.
 *
 * Nothing here touches a `LuckPerms` class: they are only loaded by [LuckPermsHook], and only once the plugin is
 * known to be enabled, so a server without it never sees a missing class.
 */
internal class LuckPermsSupport(private val plugin: Plugin) : Part {
    private var hook: AutoCloseable? = null

    /**
     * Attaches the hook if `LuckPerms` is enabled. Without it, permissions still work: only the tab completion lags.
     */
    override fun start() {
        if (!Bukkit.getPluginManager().isPluginEnabled(LUCKPERMS)) return
        try {
            val snapshots = PermissionSnapshots(plugin)
            val hook = LuckPermsHook(plugin, snapshots)
            hook.register()
            registerObserved(PermissionSnapshotListener(snapshots), plugin)
            this.hook = hook
            logger.info("Following permission changes made with $LUCKPERMS.")
        } catch (failure: Throwable) {
            logger.failed("Permission changes made with $LUCKPERMS will not be followed live", failure)
        }
    }

    override suspend fun stop() {
        hook?.close()
        hook = null
    }
}
