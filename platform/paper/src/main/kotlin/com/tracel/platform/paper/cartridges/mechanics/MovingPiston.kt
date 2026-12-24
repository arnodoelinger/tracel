package com.tracel.platform.paper.cartridges.mechanics

import com.tracel.engine.model.world.block.BlockShape

internal const val MOVING_PISTON: String = "minecraft:moving_piston"

/**
 * Whether this shape was caught mid-push by a piston.
 */
internal fun BlockShape.isMovingPiston(): Boolean = data.value.startsWith(MOVING_PISTON)
