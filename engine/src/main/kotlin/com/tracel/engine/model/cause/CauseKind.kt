package com.tracel.engine.model.cause

import com.tracel.annotations.Stored

/**
 * Why a transaction happened. Recorded on every transaction.
 */
@Stored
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
    EAT,
    ENCHANT,
    ANVIL,
    TOTEM,

    ;

    public val isBookkeeping: Boolean get() = this == ROLLBACK || this == INVOLUTION

    public val isNatural: Boolean get() = this in naturalCauses

    /**
     * Every cause that is the world's doing; hidden from lookups unless asked for.
     */
    companion {
        public val naturalCauses: Set<CauseKind> = setOf(
            NATURAL,
            LIGHTNING,
            FIRE,
            FLUID,
            GROWTH,
        )
    }
}
