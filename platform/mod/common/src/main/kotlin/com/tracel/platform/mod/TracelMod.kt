package com.tracel.platform.mod

import com.mojang.brigadier.CommandDispatcher
import com.tracel.api.admin.Admin
import com.tracel.engine.common.io.messageOrName
import com.tracel.platform.common.command.DataCommand
import com.tracel.platform.common.command.LookupCommand
import com.tracel.platform.common.command.PresetCommand
import com.tracel.platform.common.command.RollbackCommand
import com.tracel.platform.common.command.ScrubCommand
import com.tracel.platform.common.command.developerCommand
import com.tracel.platform.common.command.inspectCommand
import com.tracel.platform.common.command.inventory.InventoryDesk
import com.tracel.platform.common.command.lookup.LookupDesk
import com.tracel.platform.common.command.lookup.Lookups
import com.tracel.platform.common.command.SeeCommand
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
import com.tracel.platform.mod.command.CommandWatch
import com.tracel.platform.mod.command.Tooltip
import com.tracel.platform.mod.command.clickable
import com.tracel.platform.mod.command.gameWords
import com.tracel.platform.mod.command.registerCommands
import com.tracel.platform.mod.command.teleport
import com.tracel.platform.mod.loader.LOADER
import com.tracel.platform.mod.loader.Loader
import com.tracel.platform.mod.server.LOG
import com.tracel.platform.mod.server.ModPlatform
import com.tracel.platform.mod.server.ModTicks
import com.tracel.platform.mod.startup.ModDesk
import com.tracel.platform.mod.startup.ModRuntime
import com.tracel.platform.mod.startup.enableTracel
import com.tracel.platform.mod.watch.WorldWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import net.kyori.adventure.text.Component
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.chunk.LevelChunk
import java.nio.file.Files
import java.util.logging.Level

private const val CLOSE_MILLIS = 5_000L

/**
 * `Tracel` under a [loader], on a server and in a game that opens its own worlds.
 *
 * The loader makes one and tells it of the server.
 */
class TracelMod(private val loader: Loader) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var stoppedOnPurpose: Boolean = false

    private val desk = ModDesk(this)

    @Volatile
    internal var runtime: ModRuntime? = null; private set

    internal var server: MinecraftServer? = null; private set

    private val tree: () -> Branch

    init {
        LOADER = loader
        val tune = NothingWeCanDo(::clickable) { _, ticks, work -> ModTicks.after(ticks, work) }
        val all = commands { tune.on(tr("common.nothing")) }
        val stopped = tree(listOf(developerCommand(desk)))
        tree = { if (server == null || desk.running) all else stopped }
        Messages.tooltip = ::Tooltip
        Messages.words = gameWords
        CommandWatch.watch(tree)
    }

    /**
     * The game has made its commands, as it does with every reload.
     */
    fun commands(dispatcher: CommandDispatcher<CommandSourceStack>) {
        CommandWatch.made(dispatcher)
        registerCommands(dispatcher, tree)
    }

    /**
     * A server is about to load its worlds. Throws if it must not run.
     */
    fun starting(server: MinecraftServer): Unit = open(server)

    /**
     * The server is about to save its worlds and close them. No tick comes after this,
     * so a rollback stops where it is and goes on with the next start.
     */
    fun stopping(): Unit = scope.coroutineContext.cancelChildren()

    fun stopped() {
        stop()
        server = null
        Messages.unload()
        LOG.info("Tracel disabled.")
    }

    /**
     * [chunk] was loaded, and is [fresh] if it was made just now.
     */
    fun loaded(level: ServerLevel, chunk: LevelChunk, fresh: Boolean): Unit = WorldWatch.loaded(level, chunk, fresh)

    fun unloaded(level: ServerLevel, chunk: LevelChunk): Unit = WorldWatch.unloaded(level, chunk)

    fun unloaded(level: ServerLevel): Unit = WorldWatch.unloaded(level)

    // The game asks for commands before there is a server, so all of this looks for the runtime when it runs
    private fun commands(nothing: () -> Component): Branch {
        val version = loader.version
        val server = late<GameServer> { runtime?.gameServer }
        val admin = late<Admin> { runtime?.admin }
        val folder = Files.createDirectories(ModPlatform.path)
        val presets = PresetStore(folder.resolve("presets.toml")) { LOG.info("Updated presets.toml to version $it.") }
        val lookups = Lookups(late<LookupDesk> { runtime?.searches }, presets, server)
        val seeing = SeeCommand(
            scope = scope,
            desk = late<InventoryDesk> { runtime?.inventoryDesk },
            server = server,
        )
        return tree(
            listOf(
                LookupCommand(lookups).branch,
                nearCommand(lookups),
                seeing.branch,
                seeing.peek,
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
        version = loader.version,
        authors = loader.authors,
    )

    // Whatever is thrown here stops the server: it must not run without a ledger
    private fun open(server: MinecraftServer) {
        this.server = server
        val platform = ModPlatform(server) { stoppedOnPurpose }
        ModTicks.listen(platform.ticks)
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

    private fun stop() {
        val run = runtime
        runtime = null
        if (run != null) stopping(LOG, "storage") {
            val clean = run.close(CLOSE_MILLIS)
            if (!clean) LOG.warning("Stopped waiting for the last writes after 5 s. Shutdown goes on.")
        }
        ModTicks.listen(null)
    }
}
