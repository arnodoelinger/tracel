package com.tracel.platform.common.rollback.structure

import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.rollback.BlockOutcome
import com.tracel.engine.model.rollback.BlockOutcome.AsPlanned
import com.tracel.engine.model.rollback.BlockOutcome.Refused
import com.tracel.engine.model.rollback.BlockOutcome.Unchanged
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.rollback.block.isAir
import com.tracel.platform.common.rollback.block.makesBubbles
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.paste.PalettePaste
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.runtime.Tried

private class Pending(val live: Any, val state: Any, val outcome: BlockOutcome)

/**
 * Plain-block half of a rollback, written through [PalettePaste].
 *
 * Tiles and anything the paste cannot see fall through as `null` and go the way of the game. A write that
 * already landed never does: it would count as unchanged there and drop from the report.
 */
internal fun PalettePaste.place(world: LiveWorld, step: StructureStep.SetBlock, pass: StructurePass): BlockOutcome? {
    (val x, val y, val z) = step.at
    when (placePlain(world, x, y, z, step.target, step.expected)) {
        PalettePaste.Fast.UNCHANGED -> return Unchanged
        PalettePaste.Fast.WRITTEN -> return AsPlanned
        PalettePaste.Fast.ELSEWHERE -> return null
        PalettePaste.Fast.DRIFTED -> Unit
    }
    val pending = plan(world, step, pass) ?: return null
    if (pending.outcome is Refused) return pending.outcome
    if (!commit(x, y, z, pending.live, pending.state)) return null
    runCatching { wakeIfNeeded(world, x, y, z, step.target.traits) }.orLog(Tried.BLOCK)
    return pending.outcome
}

/**
 * Writes [target] over exactly [expected].
 */
internal fun PalettePaste.placePlain(
    world: LiveWorld,
    x: Int,
    y: Int,
    z: Int,
    target: BlockShape,
    expected: BlockShape,
): PalettePaste.Fast {
    if (capturing() || target.extras != null || expected.extras != null) return PalettePaste.Fast.ELSEWHERE
    if (BlockTrait.PUSHED in target.traits) return PalettePaste.Fast.ELSEWHERE
    val fromAir = expected.isAir
    val done = placeFast(
        x,
        y,
        z,
        stateOf(target.data.value) ?: return PalettePaste.Fast.ELSEWHERE,
        if (fromAir) null else stateOf(expected.data.value) ?: return PalettePaste.Fast.ELSEWHERE,
        target.isAir,
        fromAir,
    )
    if (done == PalettePaste.Fast.WRITTEN) runCatching { wakeIfNeeded(world, x, y, z, target.traits) }.orLog(Tried.BLOCK)
    return done
}

/**
 * The states of [tile]'s shapes for [PalettePaste.placeRun]; `null` for one that has more to it than a write.
 */
internal fun PalettePaste.runStates(tile: PackedBlocks): Array<Any?> = Array(tile.shapes.size) { slot ->
    val shape = tile.shapes[slot]
    if (shape.extras != null || BlockTrait.PUSHED in shape.traits || shape.traits.stirsBubbles) null
    else stateOf(shape.data.value)?.takeIf(::sectionOnly)
}

private val Set<BlockTrait>.stirsBubbles: Boolean get() = makesBubbles || BlockTrait.BUBBLES in this
private val Set<BlockTrait>.isTree: Boolean get() = BlockTrait.LOG in this || BlockTrait.LEAVES in this

private fun PalettePaste.wakeIfNeeded(world: LiveWorld, x: Int, y: Int, z: Int, target: Set<BlockTrait>) {
    val bubbles = target.stirsBubbles || lastRead?.let(::kinds)?.stirsBubbles == true
    if (bubbles && !bubblesSettled(x, y, z)) world.wakeBubbles(x, y, z)
    if (target.isTree && !leavesSettled(x, y, z)) world.settleLeaves(x, y, z)
}

private fun PalettePaste.plan(world: LiveWorld, step: StructureStep.SetBlock, pass: StructurePass): Pending? {
    val state = stateOf(step.target.data.value) ?: return null
    (val x, val y, val z) = step.at
    val live = read(x, y, z) ?: return null
    if (hasBlockEntity(state) || hasBlockEntity(live)) return null
    val text = asString(live)
    val match = match(text, step.expected, pass, besideFluid = { world.touchesFluid(x, y, z) })
    match.refusal(text, step.expected)?.let { return Pending(live, state, it) }
    return Pending(live, state, step.stood(BlockShape(BlockDataKey(text)), match))
}
