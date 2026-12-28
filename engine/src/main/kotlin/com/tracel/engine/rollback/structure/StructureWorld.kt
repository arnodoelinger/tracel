package com.tracel.engine.rollback.structure

import com.tracel.engine.common.CellSet
import com.tracel.engine.model.rollback.PreflightResult
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureReport
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.engine.rollback.world.SharedSink
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * What putting blocks back needs from the game: the rest of it is [StructureRestoration].
 */
public interface StructureWorld<P : Any> {
    public val fluidFreeze: FluidFreeze

    /** Preflight the world. */
    public fun preflight(steps: List<StructureStep>): PreflightResult

    /** Weather world is loaded. */
    public fun isLoaded(world: WorldId): Boolean

    /**
     * What people call [world], or `null` if it is not loaded.
     */
    public fun nameOf(world: WorldId): String?

    /**
     * Builds what a block of [shape] will need, off the thread that writes.
     */
    public fun warm(shape: BlockShape)

    /**
     * The cell whose place [step] is done in: where the thing is now, when it has moved.
     */
    public fun anchorOf(step: StructureStep): BlockPos

    /**
     * Has the place of [anchor] loaded and keeps it so. `null` if it cannot.
     */
    public suspend fun hold(anchor: BlockPos): ChunkHold?

    /**
     * Does all of the writing of [steps], which share a place, that needs no thread
     * of the world's.
     */
    public fun prepare(steps: List<StructureStep>): P

    /**
     * Runs [work] on whatever may touch the place of [anchor].
     */
    public suspend fun <T> onRegion(anchor: BlockPos, work: suspend () -> T): T

    /**
     * Group [index] and every other this thread may do right now, and nothing else.
     *
     * Each group is claimed once.
     */
    public fun claim(
        index: Int,
        groups: List<List<StructureStep>>,
        claimed: AtomicIntegerArray,
        ready: AtomicIntegerArray,
    ): List<Int>

    /**
     * Writes [groups]. Steps that must wait for another turn go
     * to [deferred]. `null` when the world is gone by now.
     */
    public suspend fun write(
        anchor: BlockPos,
        groups: List<P>,
        pass: StructurePass,
        deferred: SharedSink<StructureStep>,
    ): StructureReport?

    /**
     * Gets players out of whatever [applied] has built around them.
     */
    public suspend fun rescue(applied: List<StructureStep>)

    /**
     * Ticks the fluids at [cells], to move on from being held.
     */
    public suspend fun wake(cells: List<BlockPos>)

    public suspend fun settle(written: List<StructureStep>, asItStood: LookupRegion?, cells: Map<WorldId, CellSet>?)

    public suspend fun wakeRedstone(positions: Sequence<BlockPos>)
}
