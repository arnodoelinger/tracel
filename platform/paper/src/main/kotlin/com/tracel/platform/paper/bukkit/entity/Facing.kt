package com.tracel.platform.paper.bukkit.entity

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.bridge.block.toBlockFace
import com.tracel.platform.paper.util.geometry.facingFromPose
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.entity.Hanging

/**
 * Turns [this] to the block face closest to the pose.
 */
internal fun Hanging.face(yaw: Float, pitch: Float) {
    runCatching { setFacingDirection(facingFromPose(yaw, pitch).toBlockFace(), true) }.orLog(Tried.LOOKS, type)
}
