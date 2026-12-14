package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.HumanEntity
import java.util.*

/**
 * Entity on a shoulder (like parrots on vanilla).
 *
 * @see HumanEntity
 */
internal object ShoulderAdapter {
    private const val SEARCH_RADIUS = 48.0

    @Suppress("DEPRECATION") // Yes, shoulderEntityX is deprecated and it's strange
    fun takeOff(uuid: UUID, near: Location): Boolean {
        val world = near.world ?: return false
        for (player in world.getNearbyPlayers(near, SEARCH_RADIUS)) {
            if (!Bukkit.isOwnedByCurrentRegion(player)) continue
            if (runCatching { player.shoulderEntityLeft?.uniqueId }.getOrNull() == uuid) {
                runCatching { player.shoulderEntityLeft = null }.orLog(Tried.ITEMS)
                return true
            }
            if (runCatching { player.shoulderEntityRight?.uniqueId }.getOrNull() == uuid) {
                runCatching { player.shoulderEntityRight = null }.orLog(Tried.ITEMS)
                return true
            }
        }
        return false
    }
}
