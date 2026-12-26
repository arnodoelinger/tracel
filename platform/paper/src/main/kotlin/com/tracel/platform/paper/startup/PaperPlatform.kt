package com.tracel.platform.paper.startup

import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.server.Game
import com.tracel.platform.common.server.Platform
import com.tracel.platform.common.server.Ticks
import com.tracel.platform.game.host
import com.tracel.platform.paper.server.PaperGame
import com.tracel.platform.paper.server.PaperHost
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.killServer
import com.tracel.platform.paper.server.serverIsStopping
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.plugin.Plugin
import java.nio.file.Path
import java.util.logging.Logger

/**
 * `Paper` and `Folia` as [Platform].
 */
@Suppress("UnstableApiUsage")
internal class PaperPlatform(private val plugin: Plugin, private val halted: () -> Boolean) : Platform {
    override val version: String = plugin.pluginMeta.version
    override val authors: List<String> = plugin.pluginMeta.authors
    override val minecraft: String = plugin.server.minecraftVersion
    override val logger: Logger = plugin.logger
    override val folder: Path = plugin.dataFolder.toPath()
    override val database: Path = folder.resolve("database")
    override val ticks: Ticks = PaperTicks(plugin)
    override val game: Game = PaperGame(plugin.server.handle)
    override val mspt: Double? get() = runCatching { Bukkit.getAverageTickTime() }.getOrNull()
    override val isStopping: Boolean get() = !plugin.isEnabled || halted() || serverIsStopping()

    init {
        host = PaperHost(plugin, plugin.server.handle)
    }

    override fun stop() = killServer(plugin)
}

/**
 * [Ticks] of the regions; on `Paper` there is one.
 */
internal class PaperTicks(private val plugin: Plugin) : Ticks {
    override val onTickThread: Boolean get() = runCatching { Bukkit.isPrimaryThread() }.getOrDefault(false)
    override val current: Int? get() = runCatching { Bukkit.getCurrentTick() }.getOrNull()

    override fun execute(world: WorldId, chunkX: Int, chunkZ: Int, work: () -> Unit) =
        Bukkit.getRegionScheduler().execute(plugin, loaded(world), chunkX, chunkZ, work)

    override fun later(world: WorldId, chunkX: Int, chunkZ: Int, ticks: Long, work: () -> Unit): () -> Unit {
        val task = Bukkit.getRegionScheduler().runDelayed(plugin, loaded(world), chunkX, chunkZ, { work() }, ticks)
        return { task.cancel() }
    }

    override fun owns(world: WorldId, chunkX: Int, chunkZ: Int): Boolean =
        runCatching { Bukkit.isOwnedByCurrentRegion(loaded(world), chunkX, chunkZ) }.getOrDefault(false)

    override fun every(work: () -> Unit) {
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, { work() }, 1L, 1L)
    }

    private fun loaded(world: WorldId): World = checkNotNull(Bukkit.getWorld(world.uuid)) { "World ${world.uuid} is not loaded." }
}
