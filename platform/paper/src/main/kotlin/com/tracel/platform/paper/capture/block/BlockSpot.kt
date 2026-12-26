package com.tracel.platform.paper.capture.block

import com.tracel.platform.common.capture.blame.LiveSpot
import com.tracel.platform.game.blame.FALLS_AFTER
import com.tracel.platform.game.blame.GameSpot
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.handle
import org.bukkit.block.Block
import com.tracel.engine.model.world.BlockPos as Cell

private class BlockSpot(private val block: Block) : GameSpot(block.world.handle, block.at) {
    // The game does not say whether a block waited its tick, cane does and a torch does not
    override val answers: IntRange
        get() = if (block.type.hasGravity() || "vertical_direction=down" in block.blockData.asString) FALLS_AFTER..FALLS_AFTER
        else 0..1

    override fun other(at: Cell): LiveSpot = BlockSpot(block.world.getBlockAt(at.x, at.y, at.z))
}

internal fun Block.spot(): GameSpot = BlockSpot(this)
