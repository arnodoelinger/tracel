package com.tracel.platform.game.blame

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.game.cell
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.TraceableEntity
import net.minecraft.world.entity.vehicle.VehicleEntity
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart
import net.minecraft.world.level.block.BaseRailBlock
import net.minecraft.world.level.block.BasePressurePlateBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ButtonBlock
import net.minecraft.world.level.block.ComparatorBlock
import net.minecraft.world.level.block.DetectorRailBlock
import net.minecraft.world.level.block.DiodeBlock
import net.minecraft.world.level.block.DispenserBlock
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.level.block.ObserverBlock
import net.minecraft.world.level.block.RedstoneTorchBlock
import net.minecraft.world.level.block.SculkSensorBlock
import net.minecraft.world.level.block.TargetBlock
import net.minecraft.world.level.block.TripWireHookBlock
import net.minecraft.world.level.block.piston.PistonBaseBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.AABB

private const val TOUCH_TICKS = 2
private const val STRING = 41

/**
 * Whoever is behind this entity pressing something: the shooter of an arrow,
 * the rider of a cart, or the entity itself. An empty cart is nobody.
 */
public val Entity.presser: HolderId?
    get() = when (this) {
        is ServerPlayer -> HolderId.Player(uuid)
        is VehicleEntity -> passengers.firstOrNull { it is ServerPlayer }?.presser
        else -> (this as? TraceableEntity)?.owner?.presser ?: HolderId.Entity(uuid)
    }

/**
 * [by] sets off the signal at [pos]. Nothing happens for nobody.
 */
public fun ServerLevel.pressed(pos: BlockPos, by: HolderId?) {
    if (by != null) SignalCell.pressed(cell(pos), by)
}

/**
 * The block [state] at [pos] is getting another signal: dust, a repeater, a door.
 */
public fun ServerLevel.signalChanged(pos: BlockPos, state: BlockState) {
    if (state.block is DetectorRailBlock) {
        pressed(pos, getEntitiesOfClass(AbstractMinecart::class.java, AABB(pos)).firstNotNullOfOrNull { it.presser })
    }
    if (!state.startsSignal && !SignalCell.isAwake(pos.x, pos.y, pos.z) || !SignalCell.hasTime()) return
    val at = cell(pos)
    if (SignalCell.isTold(at)) return
    if (state.startsSignal) return SignalCell.released(at)
    Circuit(this).feeding(pos, state)?.let { SignalCell.passed(at, it) }
}

/**
 * The signal that makes the block at [pos] do what it does now,
 * or `null` if it is nobody's.
 */
public fun ServerLevel.signalAt(pos: BlockPos, state: BlockState = getBlockState(pos)): SignalCell.Mark? {
    if (!SignalCell.isAwake(pos.x, pos.y, pos.z) || !SignalCell.hasTime()) return null
    return Circuit(this).feeding(pos, state)?.takeIf { it.by != null }
}

/**
 * Who makes the block at [pos] do what it does now: whoever sent the signal,
 * or put the block there.
 */
public fun ServerLevel.signalledBy(pos: BlockPos, state: BlockState = getBlockState(pos)): HolderId? =
    signalAt(pos, state)?.by ?: TouchCell.recent(GameSpot(this, pos, state), TOUCH_TICKS)?.let(HolderId::Player)

private val BlockState.startsSignal: Boolean
    get() = block is LeverBlock || block is ButtonBlock || block is BasePressurePlateBlock || block is DetectorRailBlock ||
            block is TargetBlock || block is SculkSensorBlock

private val BlockState.isDust: Boolean get() = block === Blocks.REDSTONE_WIRE

private val BlockState.output: Direction?
    get() = when (block) {
        is DiodeBlock -> getValue(BlockStateProperties.HORIZONTAL_FACING).opposite
        is ObserverBlock -> getValue(BlockStateProperties.FACING).opposite
        else -> null
    }

private val BlockState.support: Direction
    get() = getOptionalValue(BlockStateProperties.HORIZONTAL_FACING).map(Direction::getOpposite).orElse(Direction.DOWN)

private class Circuit(private val level: ServerLevel) {
    private var found: SignalCell.Mark? = null

    fun feeding(pos: BlockPos, state: BlockState, watched: Boolean = false): SignalCell.Mark? {
        when (val block = state.block) {
            is DiodeBlock -> {
                val input = state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                from(pos, input)
                if (block is ComparatorBlock) {
                    contents(pos.relative(input), input)
                    ask(pos.relative(input.clockWise), pos)
                    ask(pos.relative(input.counterClockWise), pos)
                }
            }

            is ObserverBlock -> if (!watched) watched(pos.relative(state.getValue(BlockStateProperties.FACING)))
            is RedstoneTorchBlock -> from(pos, state.support)
            is TripWireHookBlock -> {
                val along = state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                for (step in 1..STRING) take(SignalCell.at(level.cell(pos.relative(along, step))))
            }

            else -> {
                for (side in Direction.entries) from(pos, side, dust = state.isDust)
                if (state.isDust || block is BaseRailBlock) climbing(pos)
                if (block is PistonBaseBlock || block is DispenserBlock) {
                    for (side in Direction.entries) if (side != Direction.DOWN) from(pos.above(), side)
                }
            }
        }
        return found
    }

    private fun take(mark: SignalCell.Mark?) {
        if (mark != null) found = mark.or(found)
    }

    private fun from(pos: BlockPos, side: Direction, dust: Boolean = false) {
        val beside = pos.relative(side)
        ask(beside, pos)
        if (!level.isLoaded(beside) || !level.getBlockState(beside).isRedstoneConductor(level, beside)) return
        for (next in Direction.entries) if (next != side.opposite) ask(beside.relative(next), beside, dust)
    }

    private fun ask(source: BlockPos, target: BlockPos, throughDust: Boolean = false) {
        val mark = SignalCell.at(level.cell(source)) ?: return
        val state = level.getBlockState(source)
        val output = state.output
        when {
            output != null && source.relative(output) != target -> return
            state.block is RedstoneTorchBlock && source.relative(state.support) == target -> return
            throughDust && state.isDust -> return
        }
        take(mark)
    }

    private fun climbing(pos: BlockPos) {
        for (side in Direction.Plane.HORIZONTAL) {
            val beside = pos.relative(side)
            ask(beside.above(), pos)
            ask(beside.below(), pos)
        }
    }

    private fun contents(pos: BlockPos, side: Direction) {
        take(SignalCell.fillOf(level.cell(pos)))
        if (level.isLoaded(pos) && level.getBlockState(pos).isRedstoneConductor(level, pos)) {
            take(SignalCell.fillOf(level.cell(pos.relative(side))))
        }
    }

    private fun watched(pos: BlockPos) {
        take(SignalCell.at(level.cell(pos)))
        if (found != null || !level.isLoaded(pos)) return
        val state = level.getBlockState(pos)
        TouchCell.recent(GameSpot(level, pos, state), TOUCH_TICKS)
            ?.let { take(SignalCell.startedBy(HolderId.Player(it))) }
            ?: feeding(pos, state, watched = true)
    }
}
