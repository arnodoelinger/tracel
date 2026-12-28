package com.tracel.engine.rollback.material

import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.*
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.material.delivery.Handouts
import com.tracel.engine.rollback.world.SharedSink
import java.util.*

/**
 * What putting material back needs from the game: the rest of it is [MaterialRestoration].
 */
public interface MaterialWorld {
    public val ledger: LotLedger
    public val unit: UnitOfWork
    public val handouts: Handouts
    public val preflights: List<PreflightCheck<Deltas>> // Reasons to refuse before movements

    /**
     * Those of [holders], entities, that are no longer in the world.
     */
    public suspend fun vanished(holders: Set<HolderId>): Set<HolderId>

    /**
     * Where the entities [deltas] name are now, once, for the whole job.
     *
     * Skips the [respawning] ones.
     */
    public suspend fun locate(deltas: Deltas, respawning: Set<UUID>): EntityCensus

    /**
     * What [holders] are and where, for people to read. Those that cannot be told are left out.
     */
    public suspend fun named(holders: Collection<HolderId>): Map<HolderId, String>

    /**
     * What each of [holders] has right now, for the containers and piles among them that are there.
     */
    public suspend fun contents(holders: Set<HolderId>): Deltas

    /**
     * Whether the file of [player] was last written before [millis], so nothing since then is in it.
     */
    public fun savedBefore(player: UUID, millis: Long): Boolean

    /**
     * The item forms [deltas] mention, as bytes.
     */
    public suspend fun forms(deltas: Deltas): Map<ItemKey, ByteArray>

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
        undo: Boolean,
        asOf: Long?,
        forms: Map<ItemKey, ByteArray>,
        gone: Set<HolderId>,
        census: EntityCensus,
        sink: SharedSink<Spill>,
    ): HolderRun

    /**
     * Puts [drops] on the ground again, each where [respawnAt] says. The last word of [job].
     */
    public suspend fun respawn(
        job: RollbackJobId,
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
