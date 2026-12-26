package com.tracel.platform.common.capture.blame

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.tick.tickMap
import java.util.*

/**
 * Who lit a fire, carried along as it spreads, so the house it burns down
 * is theirs to roll back.
 */
public object FireCell {
    private val byCell = tickMap<BlockPos, UUID>(TTL_TICKS, MAX_REMEMBERED)
    private val originOf = tickMap<BlockPos, CauseKind>(TTL_TICKS, MAX_REMEMBERED)

    private const val TTL_TICKS = 2_400L
    private const val MAX_REMEMBERED = 100_000

    public fun lit(at: BlockPos, player: UUID) {
        byCell.put(at, player)
    }

    public fun at(at: BlockPos?): UUID? = at?.let { byCell[it] }

    public fun litBy(at: BlockPos, origin: CauseKind) {
        originOf.put(at, origin)
    }

    public fun originAt(at: BlockPos?): CauseKind? = at?.let { originOf[it] }
}
