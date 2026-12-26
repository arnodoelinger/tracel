package com.tracel.platform.common.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.SkippedStep
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.rollback.world.World
import com.tracel.platform.common.capture.CaptureQueues
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.material.LiveProjectile
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import java.util.*

/**
 * The running server, as a rollback sees it.
 */
public class TracelLiveWorld(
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

    override fun leftUndone(skipped: List<SkippedStep>, failures: Map<HolderId, String>): Unit =
        Telemetry.leftUndone(skipped, failures)
}
