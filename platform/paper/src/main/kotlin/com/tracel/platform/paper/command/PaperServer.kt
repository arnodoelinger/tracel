package com.tracel.platform.paper.command

import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Region
import com.tracel.platform.game.server.GameNames
import com.tracel.platform.paper.integration.worldguard.Regions
import org.bukkit.Bukkit
import java.util.*

private const val NEAR_REGIONS = 3
private const val MATCHING_REGIONS = 10

/**
 * This server, as commands ask about it.
 */
internal object PaperServer : GameServer {
    override val players: List<String> get() = Bukkit.getOnlinePlayers().map { it.name }
    override val worlds: List<String> get() = Bukkit.getWorlds().map { it.name }
    override val items: List<String> get() = GameNames.items
    override val blocks: List<String> get() = GameNames.blocks
    override val entities: List<String> get() = GameNames.entities
    override val hasRegions: Boolean get() = Regions.available

    override fun everyPlayer(): List<String> = Bukkit.getOfflinePlayers().mapNotNull { it.name }

    override fun player(name: String): UUID? {
        if (name.isBlank()) return null
        Bukkit.getPlayerExact(name)?.let { return it.uniqueId }
        return Bukkit.getOfflinePlayerIfCached(name)?.takeIf { it.hasPlayedBefore() }?.uniqueId
    }

    override fun world(name: String): UUID? = Bukkit.getWorld(name)?.uid

    override fun worldName(world: UUID): String? = Bukkit.getWorld(world)?.name

    override fun region(name: String, caller: Caller): Region? = Regions.find(name, caller.player?.world)

    override fun regions(caller: Caller, typed: String): List<String> {
        val player = caller.player ?: return emptyList()
        return Regions.nearby(player, typed, if (typed.isEmpty()) NEAR_REGIONS else MATCHING_REGIONS)
    }
}
