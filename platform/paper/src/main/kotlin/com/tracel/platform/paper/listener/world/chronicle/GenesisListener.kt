package com.tracel.platform.paper.listener.world.chronicle

import com.tracel.annotations.Observes
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.shadow.GenesisAudit
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.event.world.ChunkLoadEvent

/**
 * Tells [GenesisAudit] which chunks the server makes while Tracel is here: those never need a look.
 */
internal class GenesisListener(capture: EventCapture, private val genesis: GenesisAudit) : TracelListener(capture) {
    init {
        genesis.start()
    }

    @Observes
    fun onLoad(event: ChunkLoadEvent) = event.chunk.let { genesis.loaded(WorldId(it.world.uid), it.x, it.z, event.isNewChunk) }
}
