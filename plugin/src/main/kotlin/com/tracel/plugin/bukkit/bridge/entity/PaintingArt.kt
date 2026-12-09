package com.tracel.plugin.bukkit.bridge.entity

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
        runCatching { live.setArt(ghost.art, true) }
    }
}
