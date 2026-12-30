package com.tracel.api.addon

import com.tracel.api.Experimental
import com.tracel.api.actor.Actor
import com.tracel.api.rollback.RollbackJobId
import net.kyori.adventure.text.Component

/**
 * A rollback as `@OnRollbackStarted` and `@OnRollbackFinished` see it:
 * the same value in both.
 *
 * @since 1.0.x
 */
@Experimental
public data class RollbackJob(
    /**
     * Counts rollbacks since `Tracel` started. Tells two apart, nothing more;
     * not the job number.
     */
    public val run: Long,

    /**
     * Who asked for it: a player, a plugin. `null` for the console.
     */
    public val by: Actor?,

    /**
     * How many records it takes back.
     */
    public val records: Int,
)

/**
 * How a rollback ended.
 *
 * @since 1.0.x
 */
@Experimental
public sealed interface RollbackOutcome {
    /**
     * It ran as rollback [job], for `Rollbacks.undo`.
     *
     * @property job the number to undo it by.
     * @property changed blocks and entities it changed.
     * @property skipped blocks and entities it left alone.
     * @property overwritten blocks it put back over somebody's later change.
     * @property itemsRestored whether every item went where it had to.
     */
    public data class Done(
        public val job: RollbackJobId,
        public val changed: Int,
        public val skipped: Int,
        public val overwritten: Int,
        public val itemsRestored: Boolean,
    ) : RollbackOutcome

    /**
     * It changed nothing, and [reason] says why.
     *
     * @property reason why, as a sentence.
     */
    public data class Refused(public val reason: String) : RollbackOutcome

    /**
     * It broke partway. What was done is in the rollback journal and finishes on its own.
     *
     * @property message what the failure says.
     */
    public data class Failed(public val message: String) : RollbackOutcome
}

/**
 * Lines an `@OnInspect` handler adds under a block's history.
 *
 * @since 1.0.x
 */
@Experimental
public interface InspectLines {
    /**
     * Adds [line] at the end.
     *
     * @param line one line of chat.
     */
    public fun add(line: Component)

    /**
     * Adds [text] at the end, plain.
     *
     * @param text one line, shown as it is.
     */
    public fun add(text: String): Unit = add(Component.text(text))
}
