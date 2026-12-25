package com.tracel.platform.paper.bukkit.bridge.block

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.paper.cartridges.cargo.DoubleChest
import org.bukkit.block.Block

/**
 * Holder identity for a block, including the double-chest partner.
 *
 * The numerically lesser half owns the cargo account, so both halves share one
 * [HolderId.Block].
 */
fun Block.toHolderId(): HolderId.Block {
    val other = DoubleChest.partner(this)
    if (other != null && (other.x < x || other.z < z)) {
        return HolderId.Block(WorldId(world.uid), other.x, other.y, other.z)
    }
    return HolderId.Block(WorldId(world.uid), x, y, z)
}

/**
 * The other half of a large chest.
 */
fun Block.otherHalf(): HolderId.Block? {
    val other = DoubleChest.partner(this) ?: return null
    return HolderId.Block(WorldId(other.world.uid), other.x, other.y, other.z)
}
