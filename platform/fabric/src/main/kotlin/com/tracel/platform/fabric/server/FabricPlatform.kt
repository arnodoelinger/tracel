package com.tracel.platform.fabric.server

import com.tracel.platform.common.server.Platform
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.metadata.ModMetadata
import net.minecraft.server.MinecraftServer
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Path
import java.util.logging.Logger

/**
 * `Fabric` as [Platform]. The history lives inside the world it is of.
 */
internal class FabricPlatform(private val server: MinecraftServer) : Platform {
    override val version: String = ABOUT.version.friendlyString
    override val authors: List<String> = ABOUT.authors.map { it.name }
    override val minecraft: String = FabricLoader.getInstance().getModContainer("minecraft").orElseThrow().metadata.version.friendlyString
    override val logger: Logger = LOG
    override val folder: Path = FabricLoader.getInstance().configDir.resolve(ID)
    override val database: Path = server.getWorldPath(LevelResource.ROOT).resolve(ID).resolve("database").normalize()
    override val ticks: FabricTicks = FabricTicks(server)
    override val isStopping: Boolean get() = !server.isRunning

    override fun stop() = server.halt(false)

    companion {
        const val ID: String = "tracel"

        val ABOUT: ModMetadata = FabricLoader.getInstance().getModContainer(ID).orElseThrow().metadata
    }
}
