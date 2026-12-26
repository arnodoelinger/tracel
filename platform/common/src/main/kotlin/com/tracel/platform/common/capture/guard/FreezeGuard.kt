package com.tracel.platform.common.capture.guard

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.util.concurrent.RefCount


/**
 * Holders mid-restore, closed to hoppers / droppers / minecarts.
 *
 * The lot lease dies when the ledger journals, before the world is restored. In that gap a hopper
 * under a hopper minecart steals the take, so the world and the books disagree.
 *
 * Players and piles too, for the short window a rollback moves them: a click held for a moment beats
 * a thief keeping stacks the victim was paid for.
 */
public class FreezeGuard {
    private val frozen = RefCount<HolderId>()

    /**
     * Whether an automated transfer touching [holder] has to wait.
     */
    public infix fun isFrozen(holder: HolderId): Boolean = holder in frozen

    /**
     * Refcount: two jobs on one chest, first finish must not thaw the second.
     */
    public fun freeze(holders: Collection<HolderId>) {
        for (holder in holders) frozen.hold(holder)
    }

    /**
     * Reopens what [freeze] closed.
     */
    public fun thaw(holders: Collection<HolderId>) {
        for (holder in holders) frozen.release(holder)
    }

    /**
     * [freeze] for the duration of [work], whatever [work] does or throws.
     */
    public suspend fun <T> whileFrozen(holders: Collection<HolderId>, work: suspend () -> T): T {
        // Snapshot the set: thawing a different collection leaks a freeze for the life of the server
        val held = holders.toList()
        freeze(held)
        try {
            return work()
        } finally {
            thaw(held)
        }
    }
}
