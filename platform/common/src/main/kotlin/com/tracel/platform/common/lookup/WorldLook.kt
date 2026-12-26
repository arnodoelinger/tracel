package com.tracel.platform.common.lookup

import com.tracel.api.world.LookupArea
import kotlinx.coroutines.Deferred

/**
 * A look at the world itself before someone reads its history: it finds what nobody reported.
 */
public interface WorldLook {
    /**
     * Starts looking for what was changed in [area] before `Tracel` came, `null` if there is nothing to do.
     */
    public fun before(area: LookupArea): Deferred<Unit>?

    /**
     * Writes down what changed in [area] unseen.
     */
    public suspend fun now(area: LookupArea)

    /**
     * Looks at [area] on this very thread. What comes back writes down what it found.
     */
    public fun here(area: LookupArea): suspend () -> Unit

    /**
     * Sees nothing.
     */
    public object None : WorldLook {
        override fun before(area: LookupArea): Deferred<Unit>? = null

        override suspend fun now(area: LookupArea) {}

        override fun here(area: LookupArea): suspend () -> Unit = {}
    }
}
