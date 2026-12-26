package com.tracel.platform.paper.server

import com.tracel.platform.game.server.MinecraftGame
import net.minecraft.server.MinecraftServer
import org.bukkit.Bukkit
import java.util.*

/**
 * [Game] of `Paper`, which also remembers names the game has forgotten.
 */
internal class PaperGame(server: MinecraftServer) : MinecraftGame(server) {
    override fun playerName(player: UUID): String? = Bukkit.getOfflinePlayer(player).name
}
