package com.tracel.platform.common.rollback.structure

import com.tracel.engine.common.CellSet
import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.chunkKey
import com.tracel.engine.model.world.packCell
import com.tracel.engine.rollback.structure.fluid.settleWritten
import com.tracel.engine.rollback.structure.fluid.wakeByPlace
import com.tracel.platform.common.util.collection.LongHashSet
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.rollback.block.eachAround
import com.tracel.platform.common.rollback.block.isFluid
import com.tracel.platform.common.rollback.block.isWet
import com.tracel.platform.common.rollback.block.makesBubbles
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.tick.Throttle
import com.tracel.platform.common.util.runtime.Tried

/**
 * Wakes the fluids in and around everything a job wrote, once per region,
 * after the freeze is off.
 */
internal suspend fun StructureRestorer.settleFluids(
    written: List<StructureStep>,
    asItStood: LookupRegion?,
    cells: Map<WorldId, CellSet>?,
): Unit = settleWritten(written, cells, { it.traits.isWet || it.traits.makesBubbles }) { at, index, groups, claimed, footprint ->
    inTurns(at) { throttle, world ->
        val mine = Joined.of(claimGroups(index, groups, claimed).map(groups::get))
        if (mine.isNotEmpty()) world.wakeFluids(mine, footprint.getValue(world.id), asItStood, throttle)
    }
}

/**
 * One fluid tick for each of [cells] the freeze stopped mid-move,
 * on the region that owns it, flag down.
 */
internal suspend fun StructureRestorer.wakeCells(cells: List<BlockPos>): Unit = wakeByPlace(cells) { group ->
    val _ = inTurns(group.first()) { throttle, world ->
        val cx = group.first().x shr TILE_SHIFT
        val cz = group.first().z shr TILE_SHIFT
        if (!world.owns(cx, cz) || !world.isLoaded(cx, cz)) return@inTurns
        for ((val x, val y, val z) in group) {
            throttle.yieldIfSpent { if (!world.owns(cx, cz)) return@inTurns }
            world.wakeFluid(x, y, z)
        }
    }
}

private suspend fun LiveWorld.wakeFluids(
    steps: List<StructureStep.SetBlock>,
    footprint: CellSet,
    asItStood: LookupRegion?,
    throttle: Throttle,
) {
    val owned = HashMap<Long, Boolean>()
    val woken = LongHashSet()
    val stood = asItStood?.takeIf { it.world == id }
    fun ours(x: Int, z: Int) = owned.getOrPut(chunkKey(x, z)) {
        isLoaded(x shr TILE_SHIFT, z shr TILE_SHIFT) && owns(x shr TILE_SHIFT, z shr TILE_SHIFT)
    }
    steps.eachBlock { _, x, y, z, target, _ ->
        throttle.yieldIfSpent { owned.clear() }
        if (!ours(x, z)) return@eachBlock
        val traits = target.traits
        if (traits.makesBubbles) runCatching { blockAt(x, y, z).tick() }.orLog(Tried.BLOCK)
        if (traits.isWet && (stood == null || BlockTrait.FLOWING in traits) && woken.add(packCell(x, y, z))) wakeFluid(x, y, z)
        eachAround(x, y, z) { x1, y1, z1 ->
            val key = packCell(x1, y1, z1)
            if (key in footprint || !ours(x1, z1) || stood?.containsBlock(x1, y1, z1) == true) return@eachAround
            if (woken.add(key)) wakeFluid(x1, y1, z1)
        }
    }
}

private fun LiveWorld.wakeFluid(x: Int, y: Int, z: Int) {
    val block = blockAt(x, y, z)
    if (block.traits.let { it.isFluid || BlockTrait.WATERLOGGED in it }) runCatching { block.tickFluid() }.orLog(Tried.BLOCK)
}
