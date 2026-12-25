package com.tracel.platform.paper.bukkit.rollback.structure.block.check

import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.cartridges.common.AIR
import com.tracel.platform.paper.cartridges.common.isAirLike
import com.tracel.platform.paper.cartridges.common.sameButDerived
import com.tracel.platform.paper.cartridges.hazard.onlyBurned
import com.tracel.platform.paper.features.rollback.StructureRestorer
import org.bukkit.block.Block
import org.bukkit.block.data.BlockData

/**
 * Is [block] already what [expected] wants.
 */
internal fun matchesExpected(block: Block, expected: BlockShape): Boolean {
    val data = BlockDataCache.of(expected.data)
    if (onlyBurned(block.type, data?.material)) return true
    if (data == null) return expected == AIR && block.isEmpty
    if (data.material.isAir) return block.isEmpty
    val current = block.blockData
    return current.sameState(data) || sameButDerived(current.asString, expected.data.value)
}

/**
 * Exact match: same material and same state, either by property comparison
 * or by string form.
 */
internal fun BlockData.sameState(expected: BlockData): Boolean {
    if (expected.material.isAir) return material.isAir
    if (material != expected.material) return false
    return matches(expected) || asString == expected.asString
}

/**
 * Whether it already is [target].
 */
internal fun BlockData.onTarget(target: BlockData): Boolean = sameState(target)

/**
 * Whether leaving [standing] alone is fine, even if it isn't a byte-exact [expected].
 */
internal fun StructureRestorer.acceptable(block: Block, standing: BlockShape, expected: BlockShape): Boolean {
    if (standing == expected) return true
    if (sameButDerived(standing.data.value, expected.data.value)) return true
    if (onlyBurned(block.type, BlockDataCache.of(expected.data)?.material)) return true
    if (!expected.isAirLike) return false
    return runCatching { block.isReplaceable }.getOrDefault(false)
}
