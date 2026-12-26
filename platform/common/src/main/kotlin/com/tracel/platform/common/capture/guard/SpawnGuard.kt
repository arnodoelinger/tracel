package com.tracel.platform.common.capture.guard

import com.tracel.platform.common.util.concurrent.ThreadFlag
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Suppress capture mint while we spawn our own "Move", or the entity is double-credited.
 */
public class SpawnGuard {
    private val active = ThreadFlag()
    private val tracked = ConcurrentHashMap.newKeySet<UUID>()

    /**
     * Run [action] with spawn capture off.
     */
    public fun <T> whileSpawning(action: () -> T): T {
        return active.during(action)
    }

    public val isSelfManagedSpawn: Boolean get() = active.isSet

    /**
     * This ground UUID is already on the ledger.
     *
     * Keep it until pickup / merge / despawn: a blast merge swaps UUID and
     * a later spawn would mint the survivor.
     */
    public fun track(uuid: UUID) {
        tracked.add(uuid)
    }

    /**
     * Drop the mark; the entity is gone or no longer ours to special-case.
     */
    public fun forget(uuid: UUID) {
        tracked.remove(uuid)
    }

    /**
     * [track]ed and still live. Pickup / merge skip a second credit.
     */
    public infix fun isTracked(uuid: UUID): Boolean = tracked.contains(uuid)
}
