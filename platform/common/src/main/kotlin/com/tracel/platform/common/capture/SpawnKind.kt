package com.tracel.platform.common.capture

/**
 * Who is responsible for a spawn.
 */
public enum class SpawnKind {
    /**
     * Egg, command, breeding. Log now.
     */
    IMMEDIATE,

    /**
     * Put there by a hand the game has yet to name.
     */
    PLACED,

    /**
     * Natural, portal, shoulder. Not ours.
     */
    WORLD,
}
