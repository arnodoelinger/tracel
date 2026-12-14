package com.tracel.platform.paper.bukkit.bridge.entity

import org.bukkit.entity.Entity
import org.bukkit.entity.ItemFrame

/**
 * Item frame state.
 *
 * @see ItemFrame
 */
internal object ItemFrameState : InPlaceState {
    override fun apply(live: Entity, ghost: Entity) {
        if (live !is ItemFrame || ghost !is ItemFrame) return
        live.rotation = ghost.rotation
    }
}
