package com.tracel.api.item

import com.tracel.api.write.Attribution

/**
 * Why items came out of nowhere.
 *
 * @since 1.0.x
 */
public enum class SourceKind {
    /**
     * Dropped by a mob.
     */
    MOB_DROP,

    /**
     * Made by crafting.
     */
    CRAFT,

    /**
     * Taken out of the creative inventory.
     */
    CREATIVE,

    /**
     * Given by a command.
     */
    COMMAND,

    /**
     * Were there before `Tracel` first looked: loot, or whatever was in a container already.
     */
    WORLDGEN,

    /**
     * Made by a rollback to stand in for ones that are gone.
     */
    ROLLBACK_MINT,

    /**
     * Came from somewhere `Tracel` was not logging.
     */
    UNTRACKED_GAP,

    /**
     * Just there, and nobody saw where from.
     */
    UNATTRIBUTED,

    /**
     * Given by a plugin through [Attribution].
     */
    PLUGIN,
}
