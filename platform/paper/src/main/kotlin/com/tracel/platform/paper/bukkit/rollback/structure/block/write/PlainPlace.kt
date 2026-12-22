package com.tracel.platform.paper.bukkit.rollback.structure.block.write

import com.tracel.annotations.Unstable
import com.tracel.model.rollback.BlockOutcome
import com.tracel.model.rollback.BlockOutcome.Applied
import com.tracel.model.rollback.BlockOutcome.AsPlanned
import com.tracel.model.rollback.BlockOutcome.Refused
import com.tracel.model.rollback.BlockOutcome.Unchanged
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.block.BlockDataKey
import com.tracel.model.world.block.BlockShape
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.rollback.structure.block.PalettePaste
import com.tracel.platform.paper.bukkit.rollback.structure.block.PasteShape
import com.tracel.platform.paper.bukkit.rollback.structure.block.PasteShapes
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.drifted
import com.tracel.platform.paper.cartridges.common.AIR
import com.tracel.platform.paper.cartridges.common.sameButDerived
import com.tracel.platform.paper.cartridges.common.isAirLike
import com.tracel.platform.paper.cartridges.fluid.wakesBubbles
import com.tracel.platform.paper.cartridges.hazard.onlyBurned
import com.tracel.platform.paper.cartridges.nature.isTreePart
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.Material

private sealed interface Plan

private class Ready(val outcome: BlockOutcome) : Plan

private class Pending(
    val x: Int,
    val y: Int,
    val z: Int,
    val live: Any,
    val state: Any,
    val outcome: BlockOutcome,
    val bubbles: Boolean,
    val leaves: Boolean,
) : Plan

/**
 * Plain-block half of a rollback, written through [PalettePaste].
 *
 * Tiles, captured worlds and anything the paste cannot see fall through as
 * `null` so the `Bukkit` path still runs.
 *
 * A write that already landed never falls through. `Bukkit` would treat it as
 * unchanged and drop it from the report.
 */
@Unstable
internal fun PalettePaste.place(step: StructureStep.SetBlock, force: Boolean, driftOnly: Boolean): BlockOutcome? {
    val done = placePlain(
        x = step.at.x,
        y = step.at.y,
        z = step.at.z,
        target = step.target,
        expected = step.expected,
    )
    when (done) {
        PalettePaste.Fast.UNCHANGED -> return Unchanged
        PalettePaste.Fast.WRITTEN -> return AsPlanned
        PalettePaste.Fast.BUKKIT -> return null
        PalettePaste.Fast.DRIFTED -> Unit
    }
    val pending = try {
        plan(step, force, driftOnly)
    } catch (_: Throwable) {
        return null
    }
    return when (pending) {
        null -> null
        is Ready -> pending.outcome
        is Pending -> {
            if (!commit(pending.x, pending.y, pending.z, pending.live, pending.state)) return null
            runCatching { wake(pending) }.orLog(Tried.BLOCK)
            pending.outcome
        }
    }
}

/**
 * Writes [target] over exactly [expected].
 */
internal fun PalettePaste.placePlain(x: Int, y: Int, z: Int, target: BlockShape, expected: BlockShape): PalettePaste.Fast {
    if (capturing() || target.extras != null || expected.extras != null) return PalettePaste.Fast.BUKKIT
    val to = PasteShapes.of(target)
    if (to.movingPiston) return PalettePaste.Fast.BUKKIT
    val toState = to.stateIn(this) ?: return PalettePaste.Fast.BUKKIT
    val from = PasteShapes.of(expected)
    val fromAir = from.air || (from.data == null && expected == AIR)
    val fromState = if (from.data != null && !from.air) (from.stateIn(this) ?: return PalettePaste.Fast.BUKKIT) else null
    val done = placeFast(
        x,
        y,
        z,
        toState,
        fromState,
        to.air,
        fromAir,
    )
    if (done == PalettePaste.Fast.WRITTEN) runCatching { wakeIfNeeded(x, y, z, to) }.orLog(Tried.BLOCK)
    return done
}

/**
 * The states of [tile]'s shapes for [PalettePaste.placeRun];
 * `null` for one that has more to it than a write.
 */
internal fun PalettePaste.runStates(tile: PackedBlocks): Array<Any?> = Array(tile.shapes.size) { slot ->
    val shape = tile.shapes[slot]
    val paste = PasteShapes.of(shape)
    if (shape.extras != null || paste.movingPiston || paste.leafy || paste.bubbly) null
    else paste.stateIn(this)?.takeIf(::sectionOnly)
}

private fun PalettePaste.wakeIfNeeded(x: Int, y: Int, z: Int, target: PasteShape) {
    val live = lastRead
    val bubblesWere = live != null && wakesBubbles(material(live))
    if (!target.leafy && !target.bubbly && !bubblesWere) return
    val block = world.getBlockAt(x, y, z)
    if (target.bubbly || bubblesWere) block.wakeBubbles()
    if (target.leafy) runCatching { block.settleLeaves() }.orLog(Tried.BLOCK)
}

private fun PalettePaste.plan(step: StructureStep.SetBlock, force: Boolean, driftOnly: Boolean): Plan? {
    val targetData = BlockDataCache.of(step.target.data) ?: return null
    val targetState = stateOf(targetData) ?: return null
    if (hasBlockEntity(targetState)) return null

    val x = step.at.x
    val y = step.at.y
    val z = step.at.z
    val live = read(x, y, z) ?: return null
    if (hasBlockEntity(live)) return null

    val liveAir = isAir(live)
    if (targetData.material.isAir) {
        if (liveAir) return Ready(Unchanged)
    } else if (live === targetState) {
        return Ready(Unchanged)
    }

    val expectedData = BlockDataCache.of(step.expected.data)
    val expectedState = if (expectedData != null && !expectedData.material.isAir) stateOf(expectedData) else null
    if (expectedData != null && !expectedData.material.isAir && expectedState == null) return null

    val matchesExpected = onlyBurned(material(live), expectedData?.material) || when {
        expectedData == null -> step.expected == AIR && liveAir
        expectedData.material.isAir -> liveAir
        else -> live === expectedState || sameButDerived(asString(live), step.expected.data.value)
    }
    if (!matchesExpected) {
        val forced = force && (!driftOnly || drifted(live, step.expected))
        if (!forced && (!step.expected.isAirLike || !canReplace(live))) {
            return Ready(Refused("is ${asString(live)}, expected ${step.expected.data.value}"))
        }
    }

    val exact = when {
        expectedData == null -> step.expected.isAirLike && liveAir
        expectedData.material.isAir -> liveAir
        else -> live === expectedState
    }
    val outcome = if (exact) {
        AsPlanned
    } else {
        Applied(step.copy(expected = BlockShape(BlockDataKey(asString(live)))), differed = !matchesExpected)
    }
    return Pending(
        x,
        y,
        z,
        live,
        targetState,
        outcome,
        wakesBubbles(material(live)) || wakesBubbles(targetData.material),
        isTreePart(targetData),
    )
}

private fun PalettePaste.wake(pending: Pending) {
    val above = read(pending.x, pending.y + 1, pending.z)
    val bubbleAbove = above != null && material(above) == Material.BUBBLE_COLUMN
    if (pending.bubbles || bubbleAbove) world.getBlockAt(pending.x, pending.y, pending.z).wakeBubbles()
    if (pending.leaves) world.getBlockAt(pending.x, pending.y, pending.z).settleLeaves()
}

private fun PalettePaste.drifted(live: Any, expected: BlockShape): Boolean = drifted(
    material(live),
    liquid(live),
    canReplace(live),
    ageable(live),
    waterlogged(live),
    expected,
)
