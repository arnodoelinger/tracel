package com.tracel.platform.mod.capture.block

import com.tracel.platform.mod.server.block.BlockSpot
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.BaseFireBlock
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState

/**
 * The block of [level] at [at] was [before] and is [after].
 */
internal class BlockChange(
    val level: ServerLevel,
    val at: BlockPos,
    val before: BlockState,
    val after: BlockState,
) {
    val spot: BlockSpot by lazy(LazyThreadSafetyMode.NONE) { BlockSpot(level, at, before) }
    val sameBlock: Boolean get() = before.block === after.block
    val gone: Boolean get() = after.isAir || after.block is LiquidBlock
    val lit: Boolean get() = after.block is BaseFireBlock && before.block !is BaseFireBlock
    val hardened: Boolean get() = before.block is LiquidBlock && !gone && !lit && after.fluidState.isEmpty
}
