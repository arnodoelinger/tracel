package com.tracel.plugin.bukkit.bridge.entity

import com.tracel.platform.failure.orLog
import com.tracel.plugin.util.runtime.Tried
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
