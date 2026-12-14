package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.entity.Ageable
import org.bukkit.entity.Entity

/**
 * Baby / adult age.
 *
 * @see [Ageable].
 */
internal object AgeableState : InPlaceState {
    override fun apply(live: Entity, ghost: Entity) {
        if (live !is Ageable || ghost !is Ageable) return
        runCatching { live.age = ghost.age }.orLog(Tried.LOOKS)
    }
}
