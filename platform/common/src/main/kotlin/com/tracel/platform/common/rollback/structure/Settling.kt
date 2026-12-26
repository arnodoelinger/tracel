package com.tracel.platform.common.rollback.structure

import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.block.eachAround
import com.tracel.platform.common.rollback.block.makesBubbles
import com.tracel.platform.common.rollback.block.property
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.block.traitsOf
import com.tracel.platform.common.rollback.block.with
import com.tracel.platform.common.rollback.paste.PalettePaste
import com.tracel.platform.common.rollback.world.LiveWorld

private const val LEAF_MAX_DISTANCE = 7
private const val WATER = "minecraft:water[level=0]"
private const val BUBBLES = "minecraft:bubble_column[drag=false]"

/**
 * Puts snow on the grass under what [steps] wrote, or takes it off.
 */
internal suspend fun fixSnowyGround(
    world: LiveWorld,
    steps: List<StructureStep.SetBlock>,
    owns: (Int, Int) -> Boolean,
    pace: suspend () -> Unit,
) {
    steps.eachBlock { _, x, y, z, target, expected ->
        pace()
        if (BlockTrait.SNOW !in target.traits && BlockTrait.SNOW !in expected.traits) return@eachBlock
        if (owns(x, z)) world.fixSnowy(x, y - 1, z, BlockTrait.SNOW in world.blockAt(x, y, z).traits)
    }
}

/**
 * Tells the ground at this place whether there is snow on it.
 */
internal fun LiveWorld.fixSnowy(x: Int, y: Int, z: Int, snowy: Boolean) {
    val data = blockAt(x, y, z).data
    val fixed = data.with("snowy", snowy)
    if (fixed != data) paint(x, y, z, fixed)
}

/**
 * Whether no leaf here or beside is further from a log than it should be.
 */
internal fun PalettePaste.leavesSettled(x: Int, y: Int, z: Int): Boolean {
    val state = read(x, y, z) ?: return false
    val own = logDistance(state)
    if (own < 0 || persistentLeaves(state)) return true
    eachAround(x, y, z) { x1, y1, z1 ->
        val near = read(x1, y1, z1) ?: return false
        val distance = logDistance(near)
        if (distance >= 0 && (distance + 1 < own || own + 1 < distance && !persistentLeaves(near))) return false
    }
    return true
}

/**
 * Works out how far the leaves around this place are from a log now that it is as it is.
 */
internal fun LiveWorld.settleLeaves(x: Int, y: Int, z: Int) {
    val start = settledDistance(x, y, z) ?: return
    val queue = ArrayDeque<Pair<BlockPos, Int>>()
    queue += BlockPos(id, x, y, z) to start
    while (queue.isNotEmpty()) {
        val [cell, distance] = queue.removeFirst()
        eachAround(cell.x, cell.y, cell.z) { x1, y1, z1 ->
            val leaves = blockAt(x1, y1, z1).data
            if (distance + 1 >= (leaves.decays ?: return@eachAround)) return@eachAround
            paint(x1, y1, z1, leaves.with("distance", distance + 1))
            if (distance + 1 < LEAF_MAX_DISTANCE) queue += BlockPos(id, x1, y1, z1) to distance + 1
        }
    }
}

private fun LiveWorld.settledDistance(x: Int, y: Int, z: Int): Int? {
    val data = blockAt(x, y, z).data
    if (BlockTrait.LOG in traitsOf(data)) return 0
    val own = data.decays ?: return null
    var best = own
    eachAround(x, y, z) { x1, y1, z1 ->
        val near = blockAt(x1, y1, z1).data
        val distance = if (BlockTrait.LOG in traitsOf(near)) 0 else near.distance
        if (distance != null && distance + 1 < best) best = distance + 1
    }
    if (best < own) paint(x, y, z, data.with("distance", best))
    return best.takeIf { it < LEAF_MAX_DISTANCE }
}

private val String.distance: Int? get() = if (BlockTrait.LEAVES in traitsOf(this)) property("distance")?.toIntOrNull() else null
private val String.decays: Int? get() = distance.takeIf { property("persistent") != "true" }

/**
 * Whether nothing over this place could hold a bubble column.
 */
internal fun PalettePaste.bubblesSettled(x: Int, y: Int, z: Int): Boolean {
    val above = kinds(read(x, y + 1, z) ?: return false)
    return BlockTrait.WATER !in above && BlockTrait.BUBBLES !in above
}

/**
 * Starts or stops the bubble column over this place.
 */
internal fun LiveWorld.wakeBubbles(x: Int, y: Int, z: Int) {
    val under = blockAt(x, y, z).traits
    val column = if (under.makesBubbles) BUBBLES.with("drag", BlockTrait.PULLS_BUBBLES in under) else null
    for (y1 in y + 1 until maxY) {
        val above = blockAt(x, y1, z).traits
        val bubbles = BlockTrait.BUBBLES in above
        val source = BlockTrait.WATER in above && BlockTrait.FLOWING !in above
        when {
            column != null && (source || bubbles) -> paint(x, y1, z, column)
            column == null && bubbles -> paint(x, y1, z, WATER)
            else -> return
        }
    }
}
