package com.tracel.platform.paper.listener.material.machine

import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.CargoStock
import com.tracel.platform.paper.cartridges.cargo.JukeboxPlaylist
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.GameEvent
import org.bukkit.event.world.GenericGameEvent

/**
 * A jukebox swapping discs with the chest on top of it.
 */
class JukeboxPlaylistListener(capture: EventCapture) : TracelListener(capture) {
    @Observes
    fun onGameEvent(event: GenericGameEvent) {
        if (restoring) return
        if (event.event != GameEvent.JUKEBOX_STOP_PLAY && event.event != GameEvent.JUKEBOX_PLAY) return
        val block = event.location.block
        val chest = JukeboxPlaylist.source(block) ?: return
        material.automation.settleLater(
            block.toBlockPos(),
            CauseKind.MACHINE,
            CargoStock(block),
            CargoStock(chest.block),
        )
    }
}
