package com.tracel.engine.rollback.material

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.rollback.SharedSink
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.ApplyResult
import com.tracel.model.rollback.EntityCensus
import com.tracel.model.rollback.PreflightCheck
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.Spill
import com.tracel.model.rollback.WearEnd
import com.tracel.platform.common.storage.UnitOfWork
import java.util.UUID

/**
 * What putting material back needs from the game: the rest of it is [MaterialRestoration].
 */
public interface MaterialWorld {
    public val ledger: LotLedger
    public val unit: UnitOfWork

    /**
     * Reasons to refuse before anything moves.
     */
    public val preflights: List<PreflightCheck<Map<HolderId, Map<ItemKey, Long>>>>

    /**
     * Those of [holders], entities, that are no longer in the world.
     */
    public suspend fun vanished(holders: Set<HolderId>): Set<HolderId>

    /**
     * Where the entities [deltas] name are now, once, for the whole job.
     *
     * Skips the [respawning] ones.
     */
    public suspend fun locate(deltas: Map<HolderId, Map<ItemKey, Long>>, respawning: Set<UUID>): EntityCensus

    /**
     * What each of [holders] has right now, for the containers and piles among them that are there.
     */
    public suspend fun contents(holders: Set<HolderId>): Map<HolderId, Map<ItemKey, Long>>

    /**
     * The item forms [deltas] mention, as bytes.
     */
    public suspend fun forms(deltas: Map<HolderId, Map<ItemKey, Long>>): Map<ItemKey, ByteArray>

    /**
     * Keeps [spills]: what did not fit where it was meant to go.
     */
    public suspend fun record(spills: Collection<Spill>)

    /**
     * The hands for one restore. Whatever must be shared between its calls lives in them;
     * [sink] gets the spills.
     */
    public fun begin(
        job: RollbackJobId,
        asOf: Long?,
        forms: Map<ItemKey, ByteArray>,
        gone: Set<HolderId>,
        census: EntityCensus,
        sink: SharedSink<Spill>,
    ): HolderRun

    /**
     * Puts [drops] on the ground again, each where [respawnAt] says.
     */
    public suspend fun respawn(
        drops: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
        respawnAt: Map<HolderId.ItemEntity, HolderId>,
        forms: Map<ItemKey, ByteArray>,
        sink: SharedSink<Spill>,
    ): List<Pair<HolderId, ApplyResult>>

    /**
     * Puts the damage [ends] had at [asOf] back on the tools in them,
     * and on those [leaving] for good.
     */
    public suspend fun rewear(ends: List<WearEnd>, leaving: List<LotId>, asOf: Long)
}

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
