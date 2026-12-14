package com.tracel.plugin.bukkit.bridge.entity

import com.tracel.platform.failure.orLog
import com.tracel.plugin.util.runtime.Tried
import io.papermc.paper.entity.CollarColorable
import org.bukkit.entity.Entity

/**
 * Collar dye.
 *
 * @see [CollarColorable]
 */
internal object CollarState : InPlaceState {
    override fun apply(live: Entity, ghost: Entity) {
        if (live !is CollarColorable || ghost !is CollarColorable) return
        runCatching { live.collarColor = ghost.collarColor }.orLog(Tried.LOOKS)
    }
}
