package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.engine.rollback.RollbackFeature
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.bukkit.Bukkit
import org.bukkit.event.world.WorldSaveEvent

/**
 * Tells rollbacks when what they did is on disk.
 */
internal class WorldSaveListener(
    capture: EventCapture,
    private val scope: CoroutineScope,
    private val rollbacks: RollbackFeature,
) : TracelListener(capture) {
    @Observes
    fun onSave(event: WorldSaveEvent) {
        if (event.world != Bukkit.getWorlds().firstOrNull()) return
        scope.launch { rollbacks.recovery.worldSaved() }
    }
}
