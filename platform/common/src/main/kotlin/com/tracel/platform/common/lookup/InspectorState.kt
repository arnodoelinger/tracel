package com.tracel.platform.common.lookup

import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Who has the inspector on.
 */
public class InspectorState {
    private val active: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

    /**
     * Toggle inspector.
     */
    public fun toggle(player: UUID): Boolean =
        if (active.remove(player)) false else {
            active.add(player); true
        }

    /**
     * Whether inspector is active.
     */
    public fun isActive(player: UUID): Boolean = player in active

    /**
     * Clear inspector state.
     */
    public fun clear(player: UUID) {
        active.remove(player)
    }
}
