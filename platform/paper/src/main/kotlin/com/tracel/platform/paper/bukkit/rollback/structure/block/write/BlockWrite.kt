package com.tracel.platform.paper.bukkit.rollback.structure.block.write

import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.rollback.BlockOutcome
import com.tracel.engine.model.rollback.BlockOutcome.Applied
import com.tracel.engine.model.rollback.BlockOutcome.AsPlanned
import com.tracel.engine.model.rollback.BlockOutcome.Refused
import com.tracel.engine.model.rollback.BlockOutcome.Unchanged
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.bridge.block.applyTo
import com.tracel.platform.paper.bukkit.bridge.block.mayHaveTile
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.ledger.cargoSlots
import com.tracel.platform.paper.bukkit.ledger.holdsAnything
import com.tracel.platform.paper.bukkit.ledger.resyncCargo
import com.tracel.platform.paper.bukkit.ledger.snapshot
import com.tracel.platform.paper.bukkit.ledger.takeAll
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.acceptable
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.matchesExpected
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.onTarget
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.sameState
import com.tracel.platform.paper.bukkit.rollback.structure.block.paint
import com.tracel.platform.paper.cartridges.common.isAirLike
import com.tracel.platform.paper.cartridges.mechanics.isMovingPiston
import com.tracel.platform.paper.cartridges.mechanics.ticksOnly
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.platform.paper.util.runtime.Tried
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData
import org.bukkit.inventory.ItemStack

/**
 * Apply [step]; report with the live standing shape.
 */
internal fun StructureRestorer.apply(
    block: Block,
    step: StructureStep.SetBlock,
    force: Boolean,
    dumpHeldCargo: Boolean
): BlockOutcome {
    if (step.target.isMovingPiston()) return Refused("was caught mid-push by a piston; nothing to put back")
    if (block.mayHaveTile() || step.target.extras != null || step.expected.extras != null) {
        return applyTile(block, step, force, dumpHeldCargo)
    }
    return applyPlain(block, step, force)
}

/**
 * Plain block.
 *
 * Compare parsed [BlockData], write once.
 */
internal fun StructureRestorer.applyPlain(block: Block, step: StructureStep.SetBlock, force: Boolean): BlockOutcome {
    val targetData = BlockDataCache.of(step.target.data)

    val type = block.type
    val alreadyTarget = targetData != null && when {
        targetData.material.isAir -> type.isAir
        type != targetData.material -> false
        else -> block.blockData.onTarget(targetData)
    }
    if (alreadyTarget) return Unchanged
    val matchesExpected = matchesExpected(block, step.expected)

    if (!matchesExpected && !force) {
        if (!step.expected.isAirLike || !runCatching { block.isReplaceable }.getOrDefault(false)) {
            return Refused("is ${block.blockData.asString}, expected ${step.expected.data.value}")
        }
    }

    val live = block.blockData
    val exact =
        BlockDataCache.of(step.expected.data)?.let { live.sameState(it) } ?: (step.expected.isAirLike && block.isEmpty)
    val standing = if (exact) null else live.asString

    if (targetData != null) {
        block.paint(targetData)
    } else {
        step.target.applyTo(block, physics = false)
    }
    block.wakeBubbles()
    runCatching { block.settleLeaves() }.orLog(Tried.BLOCK)

    if (standing == null) return AsPlanned
    return Applied(step.copy(expected = BlockShape(BlockDataKey(standing))), differed = !matchesExpected)
}

/**
 * Tile chest / sign / banner, etc.
 */
internal fun StructureRestorer.applyTile(
    block: Block,
    step: StructureStep.SetBlock,
    force: Boolean,
    dumpHeldCargo: Boolean
): BlockOutcome {
    if (block.blockData.asString == step.target.data.value && block.ticksOnly()) return Unchanged
    val standing = block.toShape()
    if (standing == step.target) return Unchanged

    val differed = !acceptable(block, standing, step.expected)
    if (differed && !force) {
        return Refused("is ${standing.data.value}, expected ${step.expected.data.value}")
    }

    val held = block.cargoSlots()?.takeIf { it.holdsAnything() }
    if (held != null) {
        if (step.target.isAirLike) {
            if (!dumpHeldCargo) return Refused("still holds material nobody withdrew")
            held.takeAll()
            selfManagedSpawns.whileSpawning {
                step.target.applyTo(block, physics = false)
            }
            return Applied(step.copy(expected = standing), differed)
        }
        val targetMaterial = BlockDataCache.of(step.target.data)?.material
        if (targetMaterial != block.type) {
            return Refused("a ${block.type.name.lowercase()} stands here still holding material nobody withdrew")
        }
        val carried = held.snapshot()
        step.target.applyTo(block, physics = false)
        carryOver(block, carried)
        return Applied(step.copy(expected = standing), differed)
    }

    if (step.target.isAirLike) {
        selfManagedSpawns.whileSpawning {
            step.target.applyTo(block, physics = false)
        }
    } else {
        step.target.applyTo(block, physics = false)
        if (step.expected.isAirLike) {
            block.cargoSlots()?.takeAll()
            block.resyncCargo()
        }
    }
    return Applied(step.copy(expected = standing), differed)
}

/**
 * Re-seat [saved] after the tile rewrite.
 */
internal fun carryOver(block: Block, saved: List<ItemStack?>) {
    val slots = block.cargoSlots() ?: return
    for ([slot, stack] in saved.withIndex()) {
        if (slot >= slots.size) break
        if (stack != null && !stack.isEmpty) slots.set(slot, stack)
    }
    block.resyncCargo()
}
