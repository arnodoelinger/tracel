package com.tracel.platform.paper.integration.worldedit

import com.sk89q.worldedit.world.block.BlockState
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import java.util.concurrent.ConcurrentHashMap

private val shapes = ConcurrentHashMap<BlockState, BlockShape>()

/**
 * The shape `WorldEdit`'s [state] has on the `Bukkit` side, spelled the way the rest of the log spells it.
 */
internal fun logShape(state: BlockState): BlockShape = shapes.getOrPut(state) {
    val raw = state.asString
    BlockShape(BlockDataKey(BlockDataCache.of(BlockDataKey(raw))?.asString ?: raw))
}
