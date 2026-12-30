package com.tracel.api.rollback

import com.tracel.api.actor.Actor
import com.tracel.api.item.ItemHolder
import com.tracel.api.world.NamespacedName
import java.util.*

/**
 * Why a rollback step did not happen.
 *
 * Nothing was changed, unless [Failed] says something else.
 *
 * @since 1.0.x
 */
public sealed interface RollbackError {
    /**
     * The connection was closed or the plugin disabled.
     */
    public data object Revoked : RollbackError

    /**
     * Another rollback or undo is running; only one runs at a time.
     */
    public data object Busy : RollbackError

    /**
     * The `preview` block said no to [plan].
     *
     * @property plan the plan it was shown.
     */
    public data class Declined(public val plan: RollbackPlan) : RollbackError

    /**
     * The world kept changing under it, and none of its [attempts] plans held.
     *
     * @property attempts how many times it was planned.
     */
    public data class Stale(public val attempts: Int) : RollbackError

    /**
     * It would make [lots] lots of items out of nothing, and `how` does not allow to `mint`.
     *
     * @property lots how many lots of items it would make.
     *
     * @see RollbackSpec.How.mint
     */
    public data class WouldMint(public val lots: Int) : RollbackError

    /**
     * It asks for [asked] of [what], past the [limit] the admin set.
     *
     * The limits are `entity-restore-limit` and `max-radius` in
     * [`[rollback]`](https://github.com/arnodoelinger/tracel/wiki/%C2%A73.-Configuration#312-rollback)
     * of the config.
     *
     * @property what what there is too much of: `entities` or `radius`.
     * @property limit the most it may be.
     * @property asked how much it was.
     */
    public data class OverBudget(
        public val what: String,
        public val limit: Long,
        public val asked: Long,
    ) : RollbackError

    /**
     * Some items it needs are held by other rollbacks, and [holds] says whose.
     *
     * @property holds each rollback in the way.
     */
    public data class Blocked(public val holds: List<Hold>) : RollbackError {
        /**
         * [lots] lots of items held for [job], which [by] ran; `null` for the console.
         *
         * @property job the rollback that holds them.
         * @property by who ran it.
         * @property lots how many lots it holds.
         */
        public data class Hold(public val job: RollbackJobId, public val by: Actor?, public val lots: Int)
    }

    /**
     * Somewhere it must write is out of reach: [holder] is the one it could not reach,
     * and [reason] says why.
     *
     * @property holder what could not be reached.
     * @property reason why, as a sentence.
     */
    public data class Unreachable(public val holder: ItemHolder, public val reason: String) : RollbackError

    /**
     * It writes into the world [world], and that world is not loaded: nothing is changed anywhere.
     *
     * @property world ID of the world.
     */
    public data class WorldNotLoaded(public val world: UUID) : RollbackError

    /**
     * It reaches into [holder], a container of an addon that is not installed, and [reason]
     * says what went wrong: nobody can say how to put items back there, so nothing is put
     * back anywhere.
     *
     * @property holder the container it could not reach.
     * @property reason why, as a sentence.
     */
    public data class AddonMissing(public val holder: ItemHolder.Custom, public val reason: String) : RollbackError {
        /**
         * The type of container the missing addon owns.
         */
        public val kind: NamespacedName get() = holder.kind
    }

    /**
     * There is nothing to roll back.
     */
    public data object NothingToDo : RollbackError

    /**
     * The job is not one this plugin can undo: another's, unknown, undone already,
     * or older than `undo-depth` in `config.toml`.
     *
     * An undone job is forgotten, so these cannot be told apart.
     */
    public data object NotUndoable : RollbackError

    /**
     * Rollbacks [newer] touched the same things later; undo those first.
     *
     * @property newer the rollbacks in the way.
     */
    public data class OutOfOrder(public val newer: List<RollbackJobId>) : RollbackError

    /**
     * The query asks something a rollback cannot do, and [reason] says what.
     *
     * @property reason what is wrong with it, as a sentence.
     */
    public data class Unsupported(public val reason: String) : RollbackError

    /**
     * It broke, and [message] says what's going on.
     *
     * What was done is in the rollback journal and finishes on its own.
     *
     * @property message what the failure says.
     */
    public data class Failed(public val message: String) : RollbackError
}
