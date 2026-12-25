package com.tracel.platform.fabric

import com.tracel.api.admin.AdminError
import com.tracel.api.admin.StoreStatus
import com.tracel.api.result.Res
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescue
import com.tracel.platform.common.command.statusCommand
import com.tracel.platform.common.command.tree.tracelTree
import com.tracel.platform.common.startup.isRefusal
import com.tracel.platform.common.util.runtime.stopping
import com.tracel.platform.common.util.text.Messages
import com.tracel.platform.common.util.version.isDevelopmentBuild
import com.tracel.platform.fabric.command.registerCommands
import com.tracel.platform.fabric.server.FabricPlatform
import com.tracel.platform.fabric.server.FabricTicks
import com.tracel.platform.fabric.server.LOG
import com.tracel.platform.fabric.startup.FabricRuntime
import com.tracel.platform.fabric.startup.enableTracel
import net.fabricmc.api.DedicatedServerModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.minecraft.server.MinecraftServer
import java.util.logging.Level
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

private const val CLOSE_MILLIS = 5_000L

/**
 * Entry point of `Tracel` on `Fabric`.
 */
class TracelMod : DedicatedServerModInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var runtime: FabricRuntime? = null

    override fun onInitializeServer() {
        val version = FabricPlatform.ABOUT.version.friendlyString
        // The game asks for commands before there is a server, so they look for the runtime when they run
        val tree = tracelTree(
            branches = listOf(statusCommand(scope, ::status, isDevelopmentBuild(version))),
            version = version,
            authors = FabricPlatform.ABOUT.authors.map { it.name },
        )
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ -> registerCommands(dispatcher, tree) }
        ServerLifecycleEvents.SERVER_STARTING.register(::open)
        ServerLifecycleEvents.SERVER_STOPPED.register { close() }
    }

    // Whatever is thrown here stops the server: it must not run without a ledger
    private fun open(server: MinecraftServer) {
        val platform = FabricPlatform(server)
        FabricTicks.listen(platform.ticks)
        try {
            runtime = enableTracel(server, platform)
        } catch (failure: Throwable) {
            if (failure.isRefusal) LOG.severe(failure.message)
            else LOG.log(Level.SEVERE, "Tracel failed to enable (${failure.messageOrName()}). The server cannot run without a ledger.", failure)
            throw failure
        }
    }

    private fun close() {
        val run = runtime
        runtime = null
        if (run != null) stopping(LOG, "storage") {
            val clean = run.close(CLOSE_MILLIS)
            if (!clean) LOG.warning("Stopped waiting for the last writes after 5 s. Shutdown goes on.")
        }
        FabricTicks.listen(null)
        Messages.unload()
        LOG.info("Tracel disabled.")
    }

    private suspend fun status(): Res<StoreStatus, AdminError> {
        val run = runtime ?: return Res.Err(AdminError.Revoked)
        return rescue({ failure -> Res.Err(AdminError.Failed(failure.messageOrName())) }) { Res.Ok(run.status()) }
    }
}
