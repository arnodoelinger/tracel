package com.tracel.platform.paper.rollback

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.foreign.ForeignHistory
import com.tracel.engine.rollback.RollbackHost
import com.tracel.engine.rollback.RolledBack
import com.tracel.engine.rollback.involution.InvolutionJobCoordinator
import com.tracel.engine.rollback.job.RollbackJobCoordinator
import com.tracel.engine.rollback.job.RollbackJobRepository
import com.tracel.engine.rollback.journal.Journal
import com.tracel.engine.rollback.structure.WorldRules
import com.tracel.engine.store.Counters
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.SkippedStep
import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape
import com.tracel.platform.common.storage.UnitOfWork
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.bukkit.rollback.structure.apply.redstoneCells
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.standsAlone
import com.tracel.platform.paper.bukkit.world.VanillaWorldRules
import com.tracel.platform.paper.bukkit.world.structuralPartnerOf
import com.tracel.platform.paper.capture.CaptureQueues
import com.tracel.platform.paper.cartridges.cargo.containerBlockNamed
import com.tracel.platform.paper.cartridges.common.isAirLike
import com.tracel.platform.paper.listener.support.entity.LiveProjectile
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.util.whereabouts.EntityWhereabouts
import kotlinx.coroutines.CoroutineScope
import java.util.*

/**
 * The game's side of the rollback core, the one thing it is given besides
 * its two halves.
 */
class TracelRollback internal constructor(
    override val scope: CoroutineScope,
    override val unit: UnitOfWork,
    override val counters: Counters,
    override val repo: LotRepository,
    override val ledger: LotLedger,
    override val log: TransactionLog,
    override val worldLog: WorldLog,
    override val jobs: RollbackJobRepository,
    override val rolledBack: RolledBack,
    override val foreign: ForeignHistory,
    private val whereabouts: EntityWhereabouts,
    private val frozen: FreezeGuard,
    private val captures: CaptureQueues,
    override val rollback: RollbackJobCoordinator,
    override val undo: InvolutionJobCoordinator,
    override val journal: Journal,
) : RollbackHost {
    override val rules: WorldRules get() = VanillaWorldRules

    override fun isAirLike(shape: BlockShape): Boolean = shape.isAirLike

    override fun standsAlone(shape: BlockShape): Boolean = shape.standsAlone()

    override fun holdsItems(blockData: String): Boolean = containerBlockNamed(blockData)

    override fun wears(item: ItemKey): Boolean = WornStacks.wears(item)

    override fun partnerOf(at: BlockPos, shape: BlockShape): BlockPos? = structuralPartnerOf(at, shape)

    override fun redstoneCells(steps: List<StructureStep>): Sequence<BlockPos> = steps.redstoneCells()

    override fun liveHolders(): Set<HolderId> = LiveProjectile.holders()

    override fun rememberHull(uuid: UUID, at: BlockPos) {
        whereabouts.remember(uuid, HolderId.Block(at.world, at.x, at.y, at.z))
    }

    override suspend fun <T> whileFrozen(holders: Collection<HolderId>, work: suspend () -> T): T =
        frozen.whileFrozen(holders, work)

    override suspend fun flushCapture(): Boolean = captures.flush()

    override fun leftUndone(skipped: List<SkippedStep>, failures: Map<HolderId, String>) =
        Telemetry.leftUndone(skipped, failures)
}
