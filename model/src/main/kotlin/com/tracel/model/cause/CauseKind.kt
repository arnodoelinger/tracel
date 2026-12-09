package com.tracel.model.cause

/**
 * Why a transaction happened. Recorded on every transaction.
 */
public enum class CauseKind {
    PLAYER_ACTION,
    EXPLOSION,
    MACHINE,
    CRAFT,
    BLOCK_BREAK,
    ROLLBACK,
    INVOLUTION,
    ENTITY_ACTION,
    NATURAL,
    PLUGIN,
    UNKNOWN,
    WEAR,
    PROJECTILE,
    LIGHTNING,
    FIRE,
    FLUID,
    GROWTH,
    HOPPER,
    DISPENSER,
    DROPPER,
    UNSEEN,
    PREDATES,

    ;

    public val isBookkeeping: Boolean get() = this == ROLLBACK || this == INVOLUTION

    public val isNatural: Boolean get() = this in NATURAL_CAUSES

    /**
     * Every cause that is the world's doing; hidden from lookups unless asked for.
     */
    companion {
        public val NATURAL_CAUSES: Set<CauseKind> = setOf(
            NATURAL,
            LIGHTNING,
            FIRE,
            FLUID,
            GROWTH,
        )
    }
}
