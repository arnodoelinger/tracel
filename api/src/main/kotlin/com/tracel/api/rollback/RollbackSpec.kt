package com.tracel.api.rollback

import com.tracel.api.TracelDsl
import com.tracel.api.history.RecordFilter
import java.time.Instant
import java.util.function.Consumer

/**
 * The receiver of a `rollback` block: what to take back, how, and whether to look first.
 *
 * @param what which records to begin with.
 *
 * @since 1.0.x
 */
@TracelDsl
public class RollbackSpec(what: RecordFilter = RecordFilter()) {
    /**
     * Only what happened then or earlier.
     *
     * `null` for up to now.
     */
    public var until: Instant? = null

    /**
     * Which records are taken back.
     */
    public var what: RecordFilter = what; private set

    /**
     * How they are.
     */
    public val how: How = How()

    /**
     * What [preview] was given, or `null` to go ahead without looking.
     */
    public var look: ((RollbackPlan) -> Boolean)? = null; private set

    /**
     * Only the records [build] names.
     *
     * @param build names the records, on top of what is named already.
     */
    @JvmSynthetic
    public fun what(build: RecordFilter.Builder.() -> Unit) {
        what = what.with(build)
    }

    /**
     * [what], for `Java`.
     *
     * @param build names the records, on top of what is named already.
     */
    public fun what(build: Consumer<RecordFilter.Builder>): Unit = what { build.accept(this) }

    /**
     * Left alone, it is careful: it keeps later changes, makes no items and stays
     * inside the entity limit.
     *
     * @param build what to allow.
     */
    @JvmSynthetic
    public fun how(build: How.() -> Unit): Unit = how.build()

    /**
     * [how], for `Java`.
     *
     * @param build what to allow.
     */
    public fun how(build: Consumer<How>): Unit = build.accept(how)

    /**
     * Shows [look] the plan before anything changes; `false` leaves the world as it is, and
     * [RollbackError.Declined] carries the plan.
     *
     * Warning: no other rollback runs until it answers, so never ask a player here: decline, ask,
     * and roll back on their yes.
     *
     * It is called again with a new plan if history moves on meanwhile.
     *
     * @param look answers `true` to go ahead.
     */
    public fun preview(look: (plan: RollbackPlan) -> Boolean) {
        this.look = look
    }

    /**
     * The receiver of a `how` block.
     */
    @TracelDsl
    public class How {
        /**
         * What happens to blocks somebody changed again after the history being rolled back.
         *
         * [ConflictPolicy.SKIP] by default.
         */
        public var conflicts: ConflictPolicy = ConflictPolicy.SKIP

        /**
         * Whether it may make items out of nothing to stand in for ones that are gone. Every one is
         * written down as a rollback mint.
         *
         * Off by default; a rollback that needs it then ends with [RollbackError.WouldMint].
         */
        public var mint: Boolean = false

        /**
         * Whether it may bring back more entities than the admin's limit, `entity-restore-limit` in
         * [`[rollback]`](https://github.com/arnodoelinger/tracel/wiki/%C2%A73.-Configuration#312-rollback)
         * of the config.
         *
         * A whole world often holds more.
         *
         * Off by default; a rollback that needs it then ends with [RollbackError.OverBudget].
         */
        public var manyEntities: Boolean = false

        /**
         * Whether a rollback of everything in an area, to a time before `Tracel` was here,
         * also takes the blocks there back to what the world was generated with.
         *
         * Warning: whatever was built before `Tracel` goes too, so look at [RollbackPlan.beyondHistory] first.
         *
         * Off by default.
         */
        public var beyondHistory: Boolean = false
    }
}

/**
 * What a rollback does to a block somebody changed again after the history it rolls back.
 *
 * @since 1.0.x
 */
public enum class ConflictPolicy {
    /**
     * Leave it as it is now.
     */
    SKIP,

    /**
     * Put it back anyway, over the later change.
     */
    OVERWRITE,
}
