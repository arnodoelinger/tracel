package com.tracel.platform.mod.command

import com.tracel.api.world.BlockPlace
import com.tracel.platform.common.command.Teleported
import com.tracel.platform.common.command.tree.Caller

/**
 * Puts [caller] on top of [place], unless that is past the world border.
 */
internal fun ModServer.teleport(caller: Caller, place: BlockPlace): Teleported {
    val player = (caller as ModCaller).player ?: return Teleported.NO_WORLD
    val level = level(place.world) ?: return Teleported.NO_WORLD
    if (!level.worldBorder.isWithinBounds(place.x + 0.5, place.z + 0.5)) return Teleported.OUTSIDE_BORDER
    val moved = player.teleportTo(
        /* level = */ level,
        /* x = */ place.x + 0.5,
        /* y = */ place.y + 1.0,
        /* z = */ place.z + 0.5,
        /* relatives = */ emptySet(),
        /* newYRot = */ player.yRot,
        /* newXRot = */ player.xRot,
        /* resetCamera = */ true,
    )
    return if (moved) Teleported.DONE else Teleported.NO_WORLD
}
