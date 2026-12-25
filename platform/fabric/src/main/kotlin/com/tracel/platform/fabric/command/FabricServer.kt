package com.tracel.platform.fabric.command

import com.tracel.api.fabric.id
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Region
import com.tracel.platform.fabric.server.worldName
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Files
import java.util.*
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

/**
 * This server, as commands ask about it.
 */
internal class FabricServer(private val server: MinecraftServer) : GameServer {
    override val players: List<String> get() = server.playerList.players.map { it.gameProfile.name }
    override val worlds: List<String> get() = server.allLevels.map(ServerLevel::worldName)
    override val items: List<String> by lazy { names(BuiltInRegistries.ITEM) }
    override val blocks: List<String> by lazy { names(BuiltInRegistries.BLOCK) }
    override val entities: List<String> by lazy { names(BuiltInRegistries.ENTITY_TYPE) }
    override val hasRegions: Boolean get() = false

    override fun everyPlayer(): List<String> {
        val saves = server.getWorldPath(LevelResource.PLAYER_DATA_DIR)
        if (!Files.isDirectory(saves)) return players
        val seen = saves.listDirectoryEntries("*.dat").mapNotNull { file ->
            runCatching { UUID.fromString(file.nameWithoutExtension) }.getOrNull()?.let(::cachedName)
        }
        return (seen + players).distinct()
    }

    override fun player(name: String): UUID? {
        if (name.isBlank()) return null
        server.playerList.getPlayerByName(name)?.let { return it.uuid }
        return server.services().nameToIdCache().get(name).orElse(null)?.id?.takeIf(::hasPlayed)
    }

    override fun world(name: String): UUID? = server.allLevels.firstOrNull { it.worldName == name }?.id

    override fun worldName(world: UUID): String? = level(world)?.worldName

    override fun region(name: String, caller: Caller): Region? = null

    override fun regions(caller: Caller, typed: String): List<String> = emptyList()

    /**
     * The world known by [id].
     */
    fun level(id: UUID): ServerLevel? = server.allLevels.firstOrNull { it.id == id }

    private fun hasPlayed(player: UUID): Boolean =
        Files.isRegularFile(server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve("$player.dat"))

    private fun cachedName(player: UUID): String? = server.services().nameToIdCache().get(player).orElse(null)?.name

    // The game's own go without its name
    private fun names(registry: Registry<*>): List<String> =
        registry.keySet().map { if (it.namespace == Identifier.DEFAULT_NAMESPACE) it.path else it.toString() }
}
