package com.tracel.api.history


/**
 * Why something happened. Every record has one.
 *
 * @since 1.0.x
 */
public enum class CauseKind {
    /**
     * A player did it by hand.
     */
    PLAYER_ACTION,

    /**
     * Something blew up.
     */
    EXPLOSION,

    /**
     * A machine or a command block did it.
     */
    MACHINE,

    /**
     * Something was crafted.
     */
    CRAFT,

    /**
     * A block was broken, and this came of it.
     */
    BLOCK_BREAK,

    /**
     * A rollback did it.
     */
    ROLLBACK,

    /**
     * The undo of a rollback did it.
     */
    UNDO,

    /**
     * A mob or another entity did it.
     */
    ENTITY_ACTION,

    /**
     * The world did it, in no more particular way.
     */
    NATURAL,

    /**
     * A plugin did it.
     */
    PLUGIN,

    /**
     * Nobody knows.
     */
    UNKNOWN,

    /**
     * A tool or armor wore down.
     */
    WEAR,

    /**
     * Something shot or thrown did it.
     */
    PROJECTILE,

    /**
     * Lightning struck.
     */
    LIGHTNING,

    /**
     * Fire burned or spread.
     */
    FIRE,

    /**
     * Water or lava flowed.
     */
    FLUID,

    /**
     * Something grew.
     */
    GROWTH,

    /**
     * A hopper moved it.
     */
    HOPPER,

    /**
     * A dispenser did it.
     */
    DISPENSER,

    /**
     * A dropper did it.
     */
    DROPPER,

    /**
     * The change was found afterward; nothing reported it. See
     * [unseen changes](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#226-unseen-changes).
     */
    UNSEEN,

    /**
     * It changed before `Tracel` was installed. See `before-tracel` in
     * [logging](https://github.com/arnodoelinger/tracel/wiki/%C2%A73.-Configuration#311-logging).
     */
    PREDATES,

    /**
     * Something was eaten or drunk.
     */
    EAT,

    /**
     * Something was enchanted.
     */
    ENCHANT,

    /**
     * Something was worked on an anvil.
     */
    ANVIL,

    /**
     * A totem saved somebody.
     */
    TOTEM,

    ;

    /**
     * A rollback's or an undo's own bookkeeping: history does not show it as what happened.
     */
    public val isBookkeeping: Boolean get() = this == ROLLBACK || this == UNDO

    /**
     * The world on its own. Hidden from history unless the query asks for it.
     */
    public val isNatural: Boolean get() = this in NATURAL_CAUSES

    public companion object {
        /**
         * Every cause that [isNatural].
         */
        @JvmField
        public val NATURAL_CAUSES: Set<CauseKind> = setOf(NATURAL, LIGHTNING, FIRE, FLUID, GROWTH)
    }
}
