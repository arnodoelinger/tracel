package com.tracel.platform.paper.listener.support

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.paper.bukkit.world.toPlace
import org.bukkit.Location

internal fun RedstoneTrigger.recentExplosionNear(at: Location): HolderId? = at.toPlace()?.let(::recentExplosionNear)

internal fun RedstoneTrigger.recentDispenseNear(at: Location): HolderId? = at.toPlace()?.let(::recentDispenseNear)

internal fun RedstoneTrigger.recordExplosion(from: Location, causedBy: HolderId) {
    from.toPlace()?.let { recordExplosion(it, causedBy) }
}

internal fun RedstoneTrigger.recordDispense(at: Location, causedBy: HolderId) {
    at.toPlace()?.let { recordDispense(it, causedBy) }
}
