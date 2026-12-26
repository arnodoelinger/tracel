package com.tracel.platform.game.live

import com.tracel.platform.game.freeLeftShoulder
import com.tracel.platform.game.freeRightShoulder
import com.tracel.platform.game.host
import net.minecraft.core.UUIDUtil
import net.minecraft.nbt.CompoundTag
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.phys.Vec3
import java.util.*

private const val SHOULDER_REACH = 48.0

/**
 * Takes [bird] off the shoulder it sits on near [at], if it does.
 */
internal fun unshoulder(level: ServerLevel, bird: UUID, at: Vec3): Boolean {
    fun CompoundTag.isBird() = read("UUID", UUIDUtil.CODEC).orElse(null) == bird
    for (player in level.players()) {
        if (!host.owns(player)) continue
        if (player.distanceToSqr(at) > SHOULDER_REACH * SHOULDER_REACH) continue
        when {
            player.shoulderEntityLeft.isBird() -> player.freeLeftShoulder()
            player.shoulderEntityRight.isBird() -> player.freeRightShoulder()
            else -> continue
        }
        return true
    }
    return false
}
