package com.tracel.platform.paper.bukkit.bridge.entity

import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason
import org.bukkit.event.entity.EntityPlaceEvent

/**
 * Who is responsible for this spawn.
 *
 * @see [SpawnReason]
 */
enum class SpawnKind {
    /**
     * Egg, command, breeding already in the world. Log now.
     */
    IMMEDIATE,

    /**
     * [SpawnReason.DEFAULT]. Wait for [EntityPlaceEvent].
     */
    PLACED,

    /**
     * Natural, portal, shoulder. Not ours.
     */
    WORLD,
}
