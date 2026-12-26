package com.tracel.platform.mod.command

import com.tracel.api.world.BlockPlace
import com.tracel.platform.common.command.tree.Caller

/**
 * Puts [caller] on top of [place]. Says whether its world is there.
 */
internal fun ModServer.teleport(caller: Caller, place: BlockPlace): Boolean {
    val player = (caller as ModCaller).player ?: return false
    val level = level(place.world) ?: return false
    return player.teleportTo(
        /* level = */ level,
        /* x = */ place.x + 0.5,
        /* y = */ place.y + 1.0,
        /* z = */ place.z + 0.5,
        /* relatives = */ emptySet(),
        /* newYRot = */ player.yRot,
        /* newXRot = */ player.xRot,
        /* resetCamera = */ true,
    )
}
