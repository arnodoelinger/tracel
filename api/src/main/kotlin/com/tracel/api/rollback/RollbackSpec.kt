package com.tracel.api.rollback

import com.tracel.api.TracelDsl
import com.tracel.api.Unstable
import com.tracel.api.history.What
import java.time.Instant
import java.util.function.Consumer

/**
 * The receiver of a `rollback` block: what to take back, how, and whether to look first.
 *
 * @since 1.0.x
 */
@Unstable
@TracelDsl
public class RollbackSpec(what: What = What()) {
    /**
     * Only what happened then or earlier.
     */
    public var until: Instant? = null

    /**
     * Which records are taken back.
     */
    public var what: What = what; private set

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
     */
    @JvmSynthetic
    public fun what(build: What.Builder.() -> Unit) {
        what = what.with(build)
    }

    /**
     * [what], for `Java`.
     */
    public fun what(build: Consumer<What.Builder>): Unit = what { build.accept(this) }

    /**
     * Left alone, it is careful: it keeps later changes, makes no items and stays inside the entity limit.
     */
    @JvmSynthetic
    public fun how(build: How.() -> Unit): Unit = how.build()

    /**
     * [how], for `Java`.
     */
    public fun how(build: Consumer<How>): Unit = build.accept(how)

    /**
     * Shows [look] the plan before anything changes; `false` leaves the world as it is, and
     * [RollbackError.Declined] carries the plan.
     *
     * It is called again with a new plan if history moves on meanwhile. Every other rollback waits
     * for it, so never ask a player here: decline, ask, and roll back on their yes.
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
         */
        public var conflicts: ConflictPolicy = ConflictPolicy.SKIP

        /**
         * Whether it may make items out of nothing to stand in for ones that are gone. Every one is
         * written down as a rollback mint.
         */
        public var mint: Boolean = false

        /**
         * Whether it may bring back more entities than the admin's limit.
         *
         * A whole world often holds more.
         */
        public var manyEntities: Boolean = false

        /**
         * Whether a rollback of everything in an area, to a time before `Tracel` was here,
         * also takes the blocks there back to what the world was generated with.
         *
         * Whatever was built before `Tracel` goes too, so look at [RollbackPlan.beyondHistory] first.
         */
        public var beyondHistory: Boolean = false
    }
}

/**
 * What a rollback does to a block somebody changed again after the history it rolls back.
 *
 * @since 1.0.x
 */
@Unstable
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
