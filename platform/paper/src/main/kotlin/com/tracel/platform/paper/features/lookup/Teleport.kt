package com.tracel.platform.paper.features.lookup

import com.tracel.api.world.BlockPlace
import com.tracel.platform.paper.command.player
import org.bukkit.Bukkit
import org.bukkit.Location
import com.tracel.platform.common.command.tree.Caller

/**
 * Puts [caller] on top of [place]. Says whether its world is there.
 */
internal fun teleport(caller: Caller, place: BlockPlace): Boolean {
    val player = caller.player ?: return false
    val world = Bukkit.getWorld(place.world) ?: return false
    val at = Location(world, place.x + 0.5, place.y + 1.0, place.z + 0.5)
    at.setRotation(player.location.yaw, player.location.pitch)
    player.teleportAsync(at)
    return true
}
