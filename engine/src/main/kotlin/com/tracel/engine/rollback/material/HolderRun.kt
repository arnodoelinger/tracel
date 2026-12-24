package com.tracel.engine.rollback.material

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult

/**
 * One restore's hands in the world: what the game does for each kind of holder,
 * with what the run carries along.
 *
 * Each call answers for the holders it was given and never throws a failure it can report.
 */
public interface HolderRun {
    /**
     * Drops lying about, taken from or given to.
     */
    public suspend fun ground(
        holders: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
    ): List<Pair<HolderId, ApplyResult>>

    /**
     * Entities that carry items: stands, frames, mounts.
     */
    public suspend fun cargo(holders: Map<HolderId.Entity, Map<ItemKey, Long>>): List<Pair<HolderId, ApplyResult>>

    /**
     * Holders with the same key can be done together, in one place of the world.
     */
    public fun placeOf(holder: HolderId): Any

    /**
     * What [group] needs where it is: all of one place, a turn at a time, each through [one].
     */
    public suspend fun inPlace(
        group: List<Map.Entry<HolderId, Map<ItemKey, Long>>>,
        one: suspend (HolderId, Map<ItemKey, Long>) -> Pair<HolderId, ApplyResult>,
    ): List<Pair<HolderId, ApplyResult>>

    /**
     * One holder's move, the takes before the gives.
     */
    public suspend fun apply(holder: HolderId, deltas: Map<ItemKey, Long>): ApplyResult
}
