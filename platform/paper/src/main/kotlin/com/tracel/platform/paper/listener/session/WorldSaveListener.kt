package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.services.TracelServices
import kotlinx.coroutines.launch
import org.bukkit.Bukkit
import org.bukkit.event.world.WorldSaveEvent

/**
 * Tells rollbacks when what they did is on disk.
 */
internal class WorldSaveListener(services: TracelServices) : TracelListener(services) {
    @Observes
    fun onSave(event: WorldSaveEvent) {
        if (event.world != Bukkit.getWorlds().firstOrNull()) return
        services.scope.launch { services.restoring.composite.worldSaved() }
    }
}
