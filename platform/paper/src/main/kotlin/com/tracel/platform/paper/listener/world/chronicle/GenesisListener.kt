package com.tracel.platform.paper.listener.world.chronicle

import com.tracel.annotations.Observes
import com.tracel.platform.paper.bukkit.shadow.GenesisAudit
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.services.TracelServices
import org.bukkit.event.world.ChunkLoadEvent

/**
 * Tells [GenesisAudit] which chunks the server makes while Tracel is here: those never need a look.
 */
internal class GenesisListener(services: TracelServices, private val genesis: GenesisAudit) : TracelListener(services) {
    init {
        genesis.start()
    }

    @Observes
    fun onLoad(event: ChunkLoadEvent) = genesis.loaded(event.chunk, event.isNewChunk)
}
