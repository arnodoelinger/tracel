package com.tracel.platform.common.rollback.structure

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.block.eachAround
import com.tracel.platform.common.rollback.block.isTouched
import com.tracel.platform.common.rollback.block.property
import com.tracel.platform.common.rollback.block.with
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.tick.Throttle
import com.tracel.platform.common.util.geometry.regionKey
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Whether redstone goes through this or switches it.
 */
internal val String.isRedstone: Boolean
    get() = property("powered") != null || property("power") != null || property("lit") != null

/**
 * Update redstone around what the restore wrote with physics off.
 */
internal suspend fun StructureRestorer.wakeRedstoneAt(positions: Sequence<BlockPos>) {
    val distinct = positions.distinct().toList()
    if (distinct.isEmpty()) return
    coroutineScope {
        distinct.groupBy { it.regionKey() }.values.map { group -> async { wakeRedstone(group) } }.awaitAll()
    }
}

private suspend fun StructureRestorer.wakeRedstone(group: List<BlockPos>) {
    val _ = inTurns(group.first()) { throttle, world ->
        for (at in group) {
            throttle.yieldIfSpent()
            val cx = at.x shr TILE_SHIFT
            val cz = at.z shr TILE_SHIFT
            if (world.owns(cx, cz)) world.wakeRedstone(at)
            else throttle.elsewhere(schedulers.region(HolderId.Block(at)), cx, cz) { world.wakeRedstone(at) }
        }
    }
}

private fun LiveWorld.wakeRedstone(at: BlockPos) {
    val block = blockAt(at)
    val data = block.data
    if (isTouched(data) || besideTnt(at)) return
    val flipped = when {
        data.property("powered") != null -> data.with("powered", data.property("powered") != "true")
        data.property("power") != null -> data.with("power", if (data.property("power") == "0") 1 else 0)
        data.property("lit") != null -> data.with("lit", data.property("lit") != "true")
        else -> return
    }
    block.put(flipped)
    blockAt(at).put(data, physics = true)
}

// Nothing else is unstable
private fun LiveWorld.besideTnt(at: BlockPos): Boolean {
    eachAround(at.x, at.y, at.z) { x, y, z ->
        if (runCatching { blockAt(x, y, z).data }.getOrNull()?.property("unstable") != null) return true
    }
    return false
}
