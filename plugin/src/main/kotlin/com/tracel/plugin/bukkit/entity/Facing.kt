package com.tracel.plugin.bukkit.entity

import com.tracel.platform.failure.orLog
import com.tracel.plugin.bukkit.bridge.block.toBlockFace
import com.tracel.plugin.util.geometry.facingFromPose
import com.tracel.plugin.util.runtime.Tried
import org.bukkit.entity.Hanging

/**
 * Turns [this] to the block face closest to the pose.
 */
internal fun Hanging.face(yaw: Float, pitch: Float) {
    runCatching { setFacingDirection(facingFromPose(yaw, pitch).toBlockFace(), true) }.orLog(Tried.LOOKS, type)
}
