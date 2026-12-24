package com.tracel.platform.paper.listener.support.cell

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.util.concurrent.tickMap
import org.bukkit.block.Block
import java.util.*

/**
 * Who lit a fire, carried along as it spreads, so the house it burns down is theirs to roll back.
 */
internal object FireCell {
    private const val TTL_TICKS = 2_400L
    private const val MAX_REMEMBERED = 100_000

    private val byCell = tickMap<BlockPos, UUID>(TTL_TICKS, MAX_REMEMBERED)
    private val originOf = tickMap<BlockPos, CauseKind>(TTL_TICKS, MAX_REMEMBERED)

    fun lit(block: Block, player: UUID) {
        byCell.put(block.toBlockPos(), player)
    }

    fun at(block: Block?): UUID? = block?.let { byCell[it.toBlockPos()] }

    fun litBy(block: Block, origin: CauseKind) {
        originOf.put(block.toBlockPos(), origin)
    }

    fun originAt(block: Block?): CauseKind? = block?.let { originOf[it.toBlockPos()] }
}
