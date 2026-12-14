package com.tracel.platform.paper.bukkit.bridge.entity

import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason

/**
 * Maps `Paper`'s reason onto [SpawnKind].
 *
 * Unknown reasons are [SpawnKind.WORLD].
 */
fun SpawnReason?.kind(): SpawnKind = when (this) {
    SpawnReason.DEFAULT -> SpawnKind.PLACED
    SpawnReason.COMMAND,
    SpawnReason.CUSTOM,
    SpawnReason.SPAWNER_EGG,
    SpawnReason.DISPENSE_EGG,
    SpawnReason.EGG,
    SpawnReason.BREEDING,
    SpawnReason.DUPLICATION,
    SpawnReason.BUCKET,
    SpawnReason.BUILD_SNOWMAN,
    SpawnReason.BUILD_IRONGOLEM,
    SpawnReason.BUILD_COPPERGOLEM,
    SpawnReason.BUILD_WITHER,
    SpawnReason.CURED,
    SpawnReason.SHEARED,
        -> SpawnKind.IMMEDIATE

    else -> SpawnKind.WORLD
}

/**
 * `true` when somebody made this spawn: egg, command, breeding.
 *
 * Natural wildlife is `false`.
 */
fun shouldLogSpawn(reason: SpawnReason?): Boolean = reason.kind() != SpawnKind.WORLD
