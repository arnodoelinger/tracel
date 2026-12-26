package com.tracel.platform.mod.server

import com.tracel.platform.common.server.Game
import com.tracel.platform.common.server.Platform
import com.tracel.platform.game.server.MinecraftGame
import com.tracel.platform.mod.loader.LOADER
import net.minecraft.SharedConstants
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Path
import java.util.logging.Logger

private const val NANOS_PER_MILLI = 1_000_000.0

/**
 * A server with mods as [Platform]. The history lives inside the world it is of.
 */
internal class ModPlatform(private val server: MinecraftServer, private val halted: () -> Boolean) : Platform {
    override val version: String = LOADER.version
    override val authors: List<String> = LOADER.authors
    override val minecraft: String = SharedConstants.getCurrentVersion().name()
    override val logger: Logger = LOG
    override val folder: Path = path
    override val database: Path = server.getWorldPath(LevelResource.ROOT).resolve(ID).resolve("database").normalize()
    override val ticks: ModTicks = ModTicks(server)
    override val game: Game = MinecraftGame(server)
    override val mspt: Double get() = server.averageTickTimeNanos / NANOS_PER_MILLI
    override val isStopping: Boolean get() = halted() || !server.isRunning

    override fun stop() = server.halt(false)

    companion {
        const val ID: String = "tracel"

        val path: Path get() = LOADER.configs.resolve(ID)
    }
}
