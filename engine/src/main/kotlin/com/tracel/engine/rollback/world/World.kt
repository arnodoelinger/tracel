package com.tracel.engine.rollback.world

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.SkippedStep
import com.tracel.engine.model.world.BlockPos
import java.util.UUID

/**
 * The server a rollback runs on, which goes on living meanwhile.
 */
public interface World {
    /**
     * Holders for things in flight that the world will still move on its own.
     */
    public fun inFlight(): Set<HolderId>

    /**
     * Where the entity [uuid] stands now, for whoever asks later.
     */
    public fun rememberHull(uuid: UUID, at: BlockPos)

    /**
     * Keeps writes about [holders] out of the log for as long as [work] runs.
     */
    public suspend fun <T> whileFrozen(holders: Collection<HolderId>, work: suspend () -> T): T

    /**
     * Waits until what happened so far is in the ledger. `false` if it has not got
     * there yet.
     */
    public suspend fun flushCapture(): Boolean

    /**
     * Counts what a rollback left undone.
     */
    public fun leftUndone(skipped: List<SkippedStep>, failures: Map<HolderId, String>)
}
