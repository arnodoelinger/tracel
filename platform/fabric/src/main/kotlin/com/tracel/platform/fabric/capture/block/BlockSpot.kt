package com.tracel.platform.fabric.capture.block

import com.tracel.platform.common.capture.blame.Fluid
import com.tracel.platform.common.capture.blame.LiveSpot
import com.tracel.platform.fabric.capture.Act
import com.tracel.platform.fabric.capture.Acting
import com.tracel.platform.fabric.server.cell
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.Fluids
import net.minecraft.world.level.material.LavaFluid
import net.minecraft.world.level.material.WaterFluid
import com.tracel.engine.model.world.BlockPos as Cell

private const val FALLS_AFTER = 2

/**
 * The block of [level] at [pos], which is or was [state].
 */
internal class BlockSpot(
    private val level: ServerLevel,
    private val pos: BlockPos,
    private val state: BlockState = level.getBlockState(pos),
) : LiveSpot {
    override val at: Cell = level.cell(pos)
    override val now: Long get() = level.gameTime
    override val lavaDelay: Int get() = Fluids.LAVA.getTickDelay(level)
    override val cracks: Boolean get() = state.cracksUnderfoot
    override val fluid: Fluid? get() = state.fluid

    // Whatever has its own turn waited a tick for it, the rest answers at once
    override val answers: IntRange
        get() = when (val act = Acting.acts.firstOrNull { it is Act.Loosening || it is Act.BlockTurn }) {
            is Act.Loosening -> FALLS_AFTER..FALLS_AFTER
            is Act.BlockTurn if act.at == pos -> 1..1
            else -> 0..0
        }

    override fun other(at: Cell): LiveSpot = BlockSpot(level, BlockPos(at.x, at.y, at.z))
}

internal val BlockState.fluid: Fluid?
    get() = when (fluidState.type) {
        is WaterFluid -> Fluid.WATER
        is LavaFluid -> Fluid.LAVA
        else -> null
    }
