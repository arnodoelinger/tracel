package com.tracel.api.item

/**
 * Why items left for good.
 *
 * @since 1.0.x
 */
public enum class SinkKind {
    /**
     * Destroyed in the world: burned, blown up, fallen into the void.
     */
    HAZARD,

    /**
     * Left on the ground until they despawned.
     */
    DESPAWN,

    /**
     * Burned as fuel.
     */
    BURN_FUEL,

    /**
     * Used up by crafting.
     */
    CRAFT_CONSUME,

    /**
     * Taken by a command.
     */
    COMMAND,

    /**
     * Destroyed by a rollback.
     */
    ROLLBACK_BURN,

    /**
     * Went somewhere `Tracel` was not logging.
     */
    UNTRACKED_GAP,

    /**
     * Gone, and nobody saw where to.
     */
    UNATTRIBUTED,

    /**
     * Thrown away in creative mode.
     */
    CREATIVE,
}
