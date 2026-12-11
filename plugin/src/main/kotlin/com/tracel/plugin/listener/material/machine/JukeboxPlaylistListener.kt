package com.tracel.plugin.listener.material.machine

import com.tracel.annotations.Observes
import com.tracel.model.cause.CauseKind
import com.tracel.plugin.cartridges.cargo.JukeboxPlaylist
import com.tracel.plugin.bukkit.bridge.block.toHolderId
import com.tracel.plugin.listener.TracelListener
import com.tracel.plugin.services.TracelServices
import org.bukkit.GameEvent
import org.bukkit.block.Jukebox
import org.bukkit.event.world.GenericGameEvent

/**
 * A jukebox swapping discs with the chest on top of it.
 */
class JukeboxPlaylistListener(services: TracelServices) : TracelListener(services) {
    @Observes
    fun onGameEvent(event: GenericGameEvent) {
        if (restoring) return
        if (event.event != GameEvent.JUKEBOX_STOP_PLAY && event.event != GameEvent.JUKEBOX_PLAY) return
        val block = event.location.block
        val chest = JukeboxPlaylist.source(block) ?: return
        val jukebox = block.getState(false) as? Jukebox ?: return
        material.settleLater(
            block.location,
            CauseKind.MACHINE,
            mapOf(block.toHolderId() to jukebox.inventory, chest.block.toHolderId() to chest.inventory),
        )
    }
}
