package com.tracel.platform.common.rollback.structure

import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.rollback.BlockOutcome
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.block.blockName
import com.tracel.platform.common.rollback.block.drifted
import com.tracel.platform.common.rollback.block.eachAround
import com.tracel.platform.common.rollback.block.isAir
import com.tracel.platform.common.rollback.block.onlyBurned
import com.tracel.platform.common.rollback.block.sameButDerived
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.block.traitsOf
import com.tracel.platform.common.rollback.items.all
import com.tracel.platform.common.rollback.items.clear
import com.tracel.platform.common.rollback.paste.PalettePaste
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.rollback.world.isLiquid
import com.tracel.platform.common.util.runtime.Tried

/**
 * How what stands agrees with what was expected there.
 */
internal enum class Match { EXACT, ALIKE, OVERWRITTEN, OTHER }

/**
 * Compares a plain block that stands as [live] with [expected]; one that is
 * something else is [Match.OVERWRITTEN] if this [pass] writes over it.
 */
internal fun match(live: String, expected: BlockShape, pass: StructurePass, besideFluid: () -> Boolean): Match {
    val now = traitsOf(live)
    return when {
        if (expected.isAir) BlockTrait.AIR in now else live == expected.data.value -> Match.EXACT
        onlyBurned(now, expected.traits) || sameButDerived(live, expected.data.value) -> Match.ALIKE
        pass.force && (!pass.driftOnly || drifted(live, expected, besideFluid)) -> Match.OVERWRITTEN
        expected.isAir && BlockTrait.REPLACEABLE in now -> Match.OVERWRITTEN
        else -> Match.OTHER
    }
}

internal fun Match.refusal(live: String, expected: BlockShape): BlockOutcome.Refused? =
    if (this == Match.OTHER) BlockOutcome.Refused("is $live, expected ${expected.data.value}") else null

/**
 * This step written over [standing].
 */
internal fun StructureStep.SetBlock.stood(standing: BlockShape, match: Match): BlockOutcome =
    if (match == Match.EXACT) BlockOutcome.AsPlanned
    else BlockOutcome.Applied(copy(expected = standing), differed = match == Match.OVERWRITTEN)

/**
 * Writes [step] the way of the game.
 */
internal fun StructureRestorer.apply(world: LiveWorld, step: StructureStep.SetBlock, pass: StructurePass): BlockOutcome {
    if (BlockTrait.PUSHED in step.target.traits) {
        return BlockOutcome.Refused("was caught mid-push by a piston; nothing to put back")
    }
    val block = world.blockAt(step.at)
    val besideFluid = { world.touchesFluid(step.at.x, step.at.y, step.at.z) }
    if (block.hasTile || step.target.extras != null || step.expected.extras != null) {
        return applyTile(block, step, pass, besideFluid)
    }
    val live = block.data
    if (if (step.target.isAir) BlockTrait.AIR in block.traits else live == step.target.data.value) return BlockOutcome.Unchanged
    val match = match(live, step.expected, pass, besideFluid)
    match.refusal(live, step.expected)?.let { return it }
    (val x, val y, val z) = step.at
    world.paint(x, y, z, step.target.data.value)
    world.wakeBubbles(x, y, z)
    runCatching { world.settleLeaves(x, y, z) }.orLog(Tried.BLOCK)
    return step.stood(BlockShape(BlockDataKey(live)), match)
}

/**
 * Chest / sign / banner, etc.
 */
private fun StructureRestorer.applyTile(
    block: LiveBlock,
    step: StructureStep.SetBlock,
    pass: StructurePass,
    besideFluid: () -> Boolean,
): BlockOutcome {
    val target = step.target
    if (block.data == target.data.value && block.onlyTicks) return BlockOutcome.Unchanged
    val standing = block.shape
    if (standing == target) return BlockOutcome.Unchanged
    val match = if (standing == step.expected) Match.ALIKE
    else match(standing.data.value, step.expected, pass, besideFluid).let { if (it == Match.EXACT) Match.ALIKE else it }
    match.refusal(standing.data.value, step.expected)?.let { return it }
    val held = block.slots?.all().orEmpty()
    if (held.isNotEmpty()) {
        when {
            target.isAir -> {
                if (!pass.dumpHeldCargo) return BlockOutcome.Refused("still holds material nobody withdrew")
                block.slots?.clear()
            }
            target.data.value.blockName != block.data.blockName -> return BlockOutcome.Refused(
                "a ${block.data.blockName.substringAfter(':')} stands here still holding material nobody withdrew",
            )
        }
    }
    spawns.whileSpawning { block.put(target) }
    // What the block had in it stays, what came with its picture was never there
    if (!target.isAir && (held.isNotEmpty() || step.expected.isAir)) {
        block.slots?.let { slots ->
            slots.clear()
            for ([slot, stack] in held) if (slot < slots.size) slots[slot] = stack
        }
        block.showSlots()
    }
    return step.stood(standing, match)
}

/**
 * Writes [data] with physics off: into the section if a paste is open and can see it.
 */
internal fun LiveWorld.paint(x: Int, y: Int, z: Int, data: String) {
    if (PalettePaste.current()?.replace(x, y, z, data) != true) blockAt(x, y, z).put(data)
}

internal fun LiveWorld.touchesFluid(x: Int, y: Int, z: Int): Boolean {
    eachAround(x, y, z) { x1, y1, z1 -> if (runCatching { blockAt(x1, y1, z1).isLiquid }.getOrDefault(false)) return true }
    return false
}
