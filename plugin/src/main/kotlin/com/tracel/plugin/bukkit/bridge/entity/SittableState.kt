package com.tracel.plugin.bukkit.bridge.entity

import com.tracel.platform.failure.orLog
import com.tracel.plugin.util.runtime.Tried
import org.bukkit.entity.Entity
import org.bukkit.entity.Sittable

/**
 * Sit / stand. Wolves, cats, and whoever else.
 *
 * @see [Sittable]
 */
internal object SittableState : InPlaceState {
    override fun apply(live: Entity, ghost: Entity) {
        if (live !is Sittable || ghost !is Sittable) return
        runCatching { live.isSitting = ghost.isSitting }.orLog(Tried.LOOKS)
    }
}
