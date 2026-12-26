package com.tracel.platform.common.capture

import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape

/**
 * Every kind of air, by its block state.
 */
public enum class AirBlock(public val id: String) {
    AIR("minecraft:air"),
    CAVE_AIR("minecraft:cave_air"),
    VOID_AIR("minecraft:void_air"),
}

/**
 * Air.
 */
public val AIR: BlockShape = BlockShape(BlockDataKey(AirBlock.AIR.id))

/**
 * Air-like.
 */
public val BlockShape.isAirLike: Boolean
    get() = this == AIR || data.value == AirBlock.CAVE_AIR.id || data.value == AirBlock.VOID_AIR.id
