package com.tracel.api.rollback

import com.tracel.api.Unstable
import com.tracel.api.actor.Actor
import com.tracel.api.item.ItemHolder

/**
 * A rollback or an undo the last shutdown cut short, and what became of it
 * on this start.
 *
 * @since 1.0.x
 */
@Unstable
public data class RecoveredRollback(
    /**
     * The rollback or undo that was cut short.
     */
    public val job: RollbackJobId,

    /**
     * Who ran it, or `null` for the console.
     */
    public val by: Actor?,

    /**
     * How it ended.
     */
    public val end: End,

    /**
     * Holders that may have too much or too little now, for somebody to check
     * by hand.
     */
    public val unsure: Set<ItemHolder>,
) {
    /**
     * How it ended.
     */
    public enum class End {
        /**
         * The rollback was finished.
         */
        FINISHED,

        /**
         * The rollback had hardly begun. What it changed was put back,
         * so it has to be run again.
         */
        TAKEN_BACK,

        /**
         * The undo was finished.
         */
        UNDONE,

        /**
         * It was done, but the world was not saved after it, so it was done over.
         */
        RENEWED,

        /**
         * Its world is not loaded. It is tried again on the next start.
         */
        WAITS,
    }
}
