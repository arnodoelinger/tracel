package com.tracel.platform.paper.bukkit.command

import org.bukkit.Bukkit
import java.util.*

/**
 * Resolves an offline or online player name to their UUID.
 *
 * @return `null` if no record of a player by that name exists.
 */
fun resolvePlayerUuid(name: String): UUID? {
    if (name.isBlank()) return null
    Bukkit.getPlayerExact(name)?.let { return it.uniqueId }
    val offline = Bukkit.getOfflinePlayerIfCached(name) ?: return null
    return if (offline.hasPlayedBefore()) offline.uniqueId else null
}
