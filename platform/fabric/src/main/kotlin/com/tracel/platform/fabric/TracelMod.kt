package com.tracel.platform.fabric

import com.tracel.api.admin.Admin
import com.tracel.engine.common.io.messageOrName
import com.tracel.platform.common.command.DataCommand
import com.tracel.platform.common.command.LookupCommand
import com.tracel.platform.common.command.PresetCommand
import com.tracel.platform.common.command.RollbackCommand
import com.tracel.platform.common.command.ScrubCommand
import com.tracel.platform.common.command.developerCommand
import com.tracel.platform.common.command.inspectCommand
import com.tracel.platform.common.command.lookup.LookupDesk
import com.tracel.platform.common.command.lookup.Lookups
import com.tracel.platform.common.command.nearCommand
import com.tracel.platform.common.command.preset.PresetStore
import com.tracel.platform.common.command.rollback.RollbackDesk
import com.tracel.platform.common.command.scrub.ScrubDesk
import com.tracel.platform.common.command.statusCommand
import com.tracel.platform.common.command.tpCommand
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.tracelTree
import com.tracel.platform.common.rollback.NothingWeCanDo
import com.tracel.platform.common.startup.isRefusal
import com.tracel.platform.common.util.runtime.late
import com.tracel.platform.common.util.runtime.stopping
import com.tracel.platform.common.util.text.Messages
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.version.isDevelopmentBuild
import com.tracel.platform.fabric.capture.ChronicleEvents
import com.tracel.platform.fabric.capture.RollbackWatch
import com.tracel.platform.fabric.capture.actor.ActorEvents
import com.tracel.platform.fabric.capture.entity.registerMarks
import com.tracel.platform.fabric.capture.items.ItemEvents
import com.tracel.platform.fabric.command.CommandWatch
import com.tracel.platform.fabric.command.FabricCaller
import com.tracel.platform.fabric.command.InspectEvents
import com.tracel.platform.fabric.command.Tooltip
import com.tracel.platform.fabric.command.clickable
import com.tracel.platform.fabric.command.gameWords
import com.tracel.platform.fabric.command.registerCommands
import com.tracel.platform.fabric.command.teleport
import com.tracel.platform.fabric.server.FabricPlatform
import com.tracel.platform.fabric.server.FabricTicks
import com.tracel.platform.fabric.server.LOG
import com.tracel.platform.fabric.startup.FabricRuntime
import com.tracel.platform.fabric.startup.ModDesk
import com.tracel.platform.fabric.startup.enableTracel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.kyori.adventure.text.Component
import net.minecraft.server.MinecraftServer
import java.nio.file.Files
import java.util.logging.Level

private const val CLOSE_MILLIS = 5_000L

/**
 * Entry point of `Tracel` on `Fabric`, on a server and in a game that opens its own worlds.
 */
class TracelMod : ModInitializer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var stoppedOnPurpose: Boolean = false

    private val desk = ModDesk(this)

    @Volatile
    internal var runtime: FabricRuntime? = null; private set

    internal var server: MinecraftServer? = null; private set

    override fun onInitialize() {
        val tune = NothingWeCanDo(::clickable) { _, ticks, work -> FabricTicks.after(ticks, work) }
        val all = commands { tune.on(tr("common.nothing")) }
        val stopped = tree(listOf(developerCommand(desk)))
        val tree = { if (server == null || desk.running) all else stopped }
        Messages.tooltip = ::Tooltip
        Messages.words = gameWords
        CommandWatch.watch(tree)
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            CommandWatch.made(dispatcher)
            registerCommands(dispatcher, tree)
        }
        registerMarks()
        ServerPlayConnectionEvents.JOIN.register { joined, _, _ ->
            runtime?.welcome?.joined(FabricCaller(joined.player.createCommandSourceStack()))
        }
        InspectEvents { runtime?.inspecting }.register()
        ActorEvents { runtime?.actorCapture }.register()
        ItemEvents { runtime?.itemCapture }.register()
        ChronicleEvents { runtime?.chronicle }.register()
        RollbackWatch.register()
        ServerLifecycleEvents.SERVER_STARTING.register(::open)
        ServerLifecycleEvents.SERVER_STOPPED.register { close() }
    }

    // The game asks for commands before there is a server, so all of this looks for the runtime when it runs
    private fun commands(nothing: () -> Component): Branch {
        val version = FabricPlatform.ABOUT.version.friendlyString
        val server = late<GameServer> { runtime?.gameServer }
        val admin = late<Admin> { runtime?.admin }
        val folder = Files.createDirectories(FabricPlatform.FOLDER)
        val presets = PresetStore(folder.resolve("presets.toml")) { LOG.info("Updated presets.toml to version $it.") }
        val lookups = Lookups(late<LookupDesk> { runtime?.searches }, presets, server)
        return tree(
            listOf(
                LookupCommand(lookups).branch,
                nearCommand(lookups),
                inspectCommand { caller -> runtime?.inspecting?.inspector?.toggle(caller) == true },
                tpCommand { caller, place -> runtime?.gameServer?.teleport(caller, place) == true },
                RollbackCommand(
                    scope = scope,
                    desk = late<RollbackDesk> { runtime?.rollbackDesk },
                    limits = { checkNotNull(runtime).limits },
                    presets = presets,
                    server = server,
                    nothing = nothing,
                ).branch,
                ScrubCommand(
                    scope = scope,
                    desk = late<ScrubDesk> { runtime?.scrubDesk },
                    presets = presets,
                    server = server,
                ).branch,
                PresetCommand(presets, server, nothing).branch,
                statusCommand(scope, admin::status, isDevelopmentBuild(version)),
                DataCommand(
                    scope = scope,
                    admin = admin,
                    server = server,
                    migrates = false,
                ).branch,
                developerCommand(desk),
            ),
        )
    }

    private fun tree(branches: List<Branch>) = tracelTree(
        branches = branches,
        version = FabricPlatform.ABOUT.version.friendlyString,
        authors = FabricPlatform.ABOUT.authors.map { it.name },
    )

    // Whatever is thrown here stops the server: it must not run without a ledger
    private fun open(server: MinecraftServer) {
        this.server = server
        val platform = FabricPlatform(server) { stoppedOnPurpose }
        FabricTicks.listen(platform.ticks)
        try {
            runtime = enableTracel(server, platform)
        } catch (failure: Throwable) {
            if (failure.isRefusal) LOG.severe(failure.message)
            else LOG.log(Level.SEVERE, "Tracel failed to enable (${failure.messageOrName()}). The server cannot run without a ledger.", failure)
            throw failure
        }
    }

    /**
     * Developer `Tracel` halt.
     */
    internal fun halt() {
        check(runtime != null) { "Tracel is already stopped." }
        stoppedOnPurpose = true
        stop()
        LOG.warning("Tracel was correctly stopped by a developer.")
    }

    /**
     * Developer `Tracel` start.
     */
    internal fun resume() {
        check(runtime == null) { "Tracel is already running." }
        open(checkNotNull(server))
        stoppedOnPurpose = false
        LOG.info("Tracel was started again by a developer.")
    }

    private fun close() {
        stop()
        server = null
        Messages.unload()
        LOG.info("Tracel disabled.")
    }

    private fun stop() {
        val run = runtime
        runtime = null
        if (run != null) stopping(LOG, "storage") {
            val clean = run.close(CLOSE_MILLIS)
            if (!clean) LOG.warning("Stopped waiting for the last writes after 5 s. Shutdown goes on.")
        }
        FabricTicks.listen(null)
    }
}
