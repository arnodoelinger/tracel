package com.tracel.platform.paper.capture.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.capture.material.Goods
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.game.item.Cargo
import com.tracel.platform.game.item.StackGoods
import com.tracel.platform.game.item.goods
import com.tracel.platform.game.item.layout
import com.tracel.platform.paper.capture.block.otherHalf
import com.tracel.platform.paper.capture.block.toHolderId
import com.tracel.platform.paper.listener.support.TrackedDrops
import com.tracel.platform.paper.server.bukkit
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.toLocation
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack
import net.minecraft.world.item.ItemStack as GameStack

internal class FallenStack(stack: GameStack, private val drops: TrackedDrops) : StackGoods(stack), Fallen {
    override fun drop(at: Place): HolderId.ItemEntity? = at.toLocation()?.let { drops.drop(stack.bukkit, it) }
}

/**
 * A block with something in it, about to break. Only its own half of a large chest.
 */
internal class BlockChest(block: Block, private val cargo: Cargo, private val drops: TrackedDrops) : PlacedCapture.Chest {
    override val holder: HolderId.Block = block.toHolderId()
    override val remainder: HolderId.Block? = block.otherHalf()

    override fun slots() = cargo.layout()

    override fun unload(): List<Fallen> = cargo.takeAll().map { FallenStack(it, drops) }
}

internal fun ItemStack.goods(): Goods = handle.goods()
