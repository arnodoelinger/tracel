package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.engine.common.io.orLog
import com.tracel.platform.common.util.runtime.Tried
import org.bukkit.entity.Entity
import org.bukkit.entity.Tameable

/**
 * Owner and tamed flag.
 *
 * @see [Tameable]
 */
internal object TameableState : InPlaceState {
    override fun apply(live: Entity, ghost: Entity) {
        if (live !is Tameable || ghost !is Tameable) return
        runCatching {
            live.owner = ghost.owner
            // A horse without an owner is not tame, says Bukkit
            live.isTamed = ghost.isTamed
        }.orLog(Tried.LOOKS)
    }
}
