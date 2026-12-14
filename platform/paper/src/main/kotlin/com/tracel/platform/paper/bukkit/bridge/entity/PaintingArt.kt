package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.entity.Entity
import org.bukkit.entity.Painting

/**
 * Painting art.
 *
 * @see Painting
 */
internal object PaintingArt : InPlaceState {
    override fun apply(live: Entity, ghost: Entity) {
        if (live !is Painting || ghost !is Painting) return
        runCatching { live.setArt(ghost.art, true) }.orLog(Tried.LOOKS)
    }
}
