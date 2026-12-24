package com.tracel.platform.paper.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.SkippedStep
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.rollback.world.World
import com.tracel.platform.paper.capture.CaptureQueues
import com.tracel.platform.paper.listener.support.entity.LiveProjectile
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.util.whereabouts.EntityWhereabouts
import java.util.UUID

/**
 * The running server, as a rollback sees it.
 */
internal class TracelLiveWorld(
    private val whereabouts: EntityWhereabouts,
    private val frozen: FreezeGuard,
    private val captures: CaptureQueues,
) : World {
    override fun inFlight(): Set<HolderId> = LiveProjectile.holders()

    override fun rememberHull(uuid: UUID, at: BlockPos) {
        whereabouts.remember(uuid, HolderId.Block(at.world, at.x, at.y, at.z))
    }

    override suspend fun <T> whileFrozen(holders: Collection<HolderId>, work: suspend () -> T): T =
        frozen.whileFrozen(holders, work)

    override suspend fun flushCapture(): Boolean = captures.flush()

    override fun leftUndone(skipped: List<SkippedStep>, failures: Map<HolderId, String>) =
        Telemetry.leftUndone(skipped, failures)
}
