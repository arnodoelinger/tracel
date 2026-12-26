package com.tracel.platform.mod.capture.block

import com.tracel.platform.common.capture.blame.LiveSpot
import com.tracel.platform.game.blame.FALLS_AFTER
import com.tracel.platform.game.blame.GameSpot
import com.tracel.platform.mod.capture.Act
import com.tracel.platform.mod.capture.Acting
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState
import com.tracel.engine.model.world.BlockPos as Cell

/**
 * [GameSpot] that knows what the game is busy with.
 */
internal class BlockSpot(level: ServerLevel, pos: BlockPos, known: BlockState? = null) : GameSpot(level, pos, known) {
    // Whatever has its own turn waited a tick for it, the rest answers at once
    override val answers: IntRange
        get() = when (val act = Acting.acts.firstOrNull { it is Act.Loosening || it is Act.BlockTurn }) {
            is Act.Loosening -> FALLS_AFTER..FALLS_AFTER
            is Act.BlockTurn if act.at == pos -> 1..1
            else -> 0..0
        }

    override fun other(at: Cell): LiveSpot = BlockSpot(level, BlockPos(at.x, at.y, at.z))
}
