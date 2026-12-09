package com.tracel.plugin.listener.world.chronicle

import com.tracel.annotations.Observes
import com.tracel.plugin.bukkit.shadow.GenesisAudit
import com.tracel.plugin.listener.TracelListener
import com.tracel.plugin.services.TracelServices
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
