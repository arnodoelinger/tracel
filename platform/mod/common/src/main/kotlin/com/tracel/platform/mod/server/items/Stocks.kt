package com.tracel.platform.mod.server.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.game.cell
import com.tracel.platform.game.item.Cargo
import com.tracel.platform.game.item.StackGoods
import com.tracel.platform.game.item.holderAt
import com.tracel.platform.game.item.layout
import com.tracel.platform.game.item.partnerOf
import com.tracel.platform.mod.capture.items.OwnDrops
import com.tracel.platform.mod.watch.Act
import com.tracel.platform.mod.watch.Acting
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.ItemStack

internal class FallenStack(
    stack: ItemStack,
    private val level: ServerLevel,
    private val drops: OwnDrops,
) : StackGoods(stack), Fallen {
    override fun drop(at: Place): HolderId.ItemEntity = drops.drop(level, stack, at)
}

/**
 * A block with something in it, about to break. Only its own half of a large chest.
 */
internal class BlockChest(
    private val level: ServerLevel,
    at: BlockPos,
    private val cargo: Cargo,
    private val drops: OwnDrops,
) : PlacedCapture.Chest {
    override val holder: HolderId.Block = level.holderAt(at)
    override val remainder: HolderId.Block? = level.partnerOf(at)?.let { HolderId.Block(level.cell(it)) }

    override fun slots() = cargo.layout()

    // The disc and the book leave without a word to history: the block is about to break
    override fun unload(): List<Fallen> =
        Acting.during(Act.Settling) { cargo.takeAll() }.map { FallenStack(it, level, drops) }
}
