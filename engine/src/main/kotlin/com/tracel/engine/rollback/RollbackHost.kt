package com.tracel.engine.rollback

import com.tracel.engine.foreign.ForeignHistory
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.log.RolledBack
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.rollback.involution.InvolutionJobCoordinator
import com.tracel.engine.rollback.job.RollbackJobCoordinator
import com.tracel.engine.rollback.job.record.RollbackJobRepository
import com.tracel.engine.rollback.journal.Journal
import com.tracel.engine.rollback.plan.WorldQuery
import com.tracel.engine.rollback.result.report.SkippedStep
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.engine.rollback.structure.WorldRules
import com.tracel.engine.store.Counters
import com.tracel.engine.world.WorldLog
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape
import com.tracel.platform.storage.UnitOfWork
import kotlinx.coroutines.CoroutineScope
import java.util.UUID

/**
 * Everything the rollback core needs from outside it: the books it reads and writes,
 * and the few things only the game can answer.
 */
public interface RollbackHost {
    public val worldLog: WorldLog
    public val log: TransactionLog
    public val repo: LotRepository
    public val ledger: LotLedger
    public val counters: Counters
    public val jobs: RollbackJobRepository
    public val rolledBack: RolledBack
    public val foreign: ForeignHistory
    public val unit: UnitOfWork

    public val rollback: RollbackJobCoordinator
    public val undo: InvolutionJobCoordinator
    public val journal: Journal

    public val scope: CoroutineScope
    public val worldQuery: WorldQuery
    public val rules: WorldRules

    /**
     * Whether [shape] is nothing, in whatever kinds of nothing the game has.
     */
    public fun isAirLike(shape: BlockShape): Boolean

    /**
     * Whether [shape] needs nothing around it to stay where it is.
     */
    public fun standsAlone(shape: BlockShape): Boolean

    /**
     * Whether the block with this data keeps items in it.
     */
    public fun holdsItems(blockData: String): Boolean

    /**
     * Whether [item] loses something by being used, so that taking it back needs its wear.
     */
    public fun wears(item: ItemKey): Boolean

    /**
     * The cell, if any, that [shape] pairs with: the other half of something one block cannot hold.
     */
    public fun partnerOf(at: BlockPos, shape: BlockShape): BlockPos?

    /**
     * Cells among [steps] whose neighbors must hear that they changed.
     */
    public fun redstoneCells(steps: Iterable<StructureStep>): Sequence<BlockPos>

    /**
     * Holders for things in flight that the world will still move on its own.
     */
    public fun liveHolders(): Set<HolderId>

    /**
     * Where the entity [uuid] stands now, for whoever asks later.
     */
    public fun rememberHull(uuid: UUID, at: BlockPos)

    /**
     * Keeps writes about [holders] out of the log for as long as [work] runs.
     */
    public suspend fun <T> whileFrozen(holders: Collection<HolderId>, work: suspend () -> T): T

    /**
     * Waits until what happened so far is on the books. `false` if it has not got there yet.
     */
    public suspend fun flushCapture(): Boolean

    /**
     * Counts what a rollback left undone.
     */
    public fun leftUndone(skipped: List<SkippedStep>, failures: Map<HolderId, String>)
}
