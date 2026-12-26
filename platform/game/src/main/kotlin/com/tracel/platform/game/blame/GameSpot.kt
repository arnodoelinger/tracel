package com.tracel.platform.game.blame

import com.tracel.platform.common.capture.blame.Fluid
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.LiveSpot
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.game.block.cracksUnderfoot
import com.tracel.platform.game.block.fluid
import com.tracel.platform.game.block.melts
import com.tracel.platform.game.cell
import com.tracel.platform.game.host
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.Fluids
import java.util.*
import com.tracel.engine.model.world.BlockPos as Cell

/**
 * How long whatever falls waits before it does.
 */
public const val FALLS_AFTER: Int = 2

/**
 * The block of [level] at [pos], which is or was [known].
 *
 * As it is, it answers at once.
 */
public open class GameSpot(
    protected val level: ServerLevel,
    protected val pos: BlockPos,
    known: BlockState? = null,
) : LiveSpot {
    protected val state: BlockState by lazy(LazyThreadSafetyMode.NONE) { known ?: level.getBlockState(pos) }

    override val at: Cell = level.cell(pos)
    override val now: Long get() = host.tickOf(level)
    override val lavaDelay: Int get() = Fluids.LAVA.getTickDelay(level)
    override val cracks: Boolean get() = state.cracksUnderfoot
    override val fluid: Fluid? get() = state.fluid
    override val answers: IntRange get() = 0..0

    public val isEmpty: Boolean get() = state.isAir

    public val undoneBy: UUID?
        get() = if (state.melts(level, pos)) null
        else TouchCell.causeOf(this) ?: if (fluid != null) FluidCell.ownerOf(this) else null

    override fun other(at: Cell): LiveSpot = GameSpot(level, BlockPos(at.x, at.y, at.z))
}
