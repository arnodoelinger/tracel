package com.tracel.platform.paper.command

import com.tracel.api.world.BlockPlace
import com.tracel.platform.common.command.Teleported
import com.tracel.platform.common.command.tree.Caller
import org.bukkit.Bukkit
import org.bukkit.Location

/**
 * Puts [caller] on top of [place], unless that is past the world border.
 */
internal fun teleport(caller: Caller, place: BlockPlace): Teleported {
    val player = caller.player ?: return Teleported.NO_WORLD
    val world = Bukkit.getWorld(place.world) ?: return Teleported.NO_WORLD
    val at = Location(world, place.x + 0.5, place.y + 1.0, place.z + 0.5)
    if (!world.worldBorder.isInside(at)) return Teleported.OUTSIDE_BORDER
    at.setRotation(player.location.yaw, player.location.pitch)
    player.teleportAsync(at)
    return Teleported.DONE
}
