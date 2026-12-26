package com.tracel.platform.paper.bukkit.bridge.block

import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.blame.Fluid
import com.tracel.platform.common.capture.blame.LiveSpot
import com.tracel.platform.paper.bukkit.server.BlockClock
import com.tracel.platform.paper.cartridges.fluid.fluidOf
import com.tracel.platform.paper.cartridges.hazard.cracksUnderfoot
import org.bukkit.block.Block

private const val FALLS_AFTER = 2

private class BlockSpot(private val block: Block) : LiveSpot {
    override val at: BlockPos = block.toBlockPos()
    override val now: Long get() = BlockClock.now(block.world)
    override val fluid: Fluid? get() = fluidOf(block)
    override val lavaDelay: Int get() = BlockClock.lavaDelay(block.world)
    override val cracks: Boolean get() = block.type.cracksUnderfoot()

    // The game does not say whether a block waited its tick, cane does and a torch does not
    override val answers: IntRange
        get() = if (block.type.hasGravity() || "vertical_direction=down" in block.blockData.asString) FALLS_AFTER..FALLS_AFTER
        else 0..1

    override fun other(at: BlockPos): LiveSpot = block.world.getBlockAt(at.x, at.y, at.z).spot()
}

internal fun Block.spot(): LiveSpot = BlockSpot(this)
