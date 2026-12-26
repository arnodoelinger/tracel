package com.tracel.platform.paper.capture.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.capture.material.Goods
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.paper.bukkit.bridge.block.otherHalf
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.item.*
import com.tracel.platform.paper.bukkit.ledger.CargoSlots
import com.tracel.platform.paper.bukkit.ledger.cargoSlots
import com.tracel.platform.paper.bukkit.ledger.resyncCargo
import com.tracel.platform.paper.bukkit.ledger.takeAll
import com.tracel.platform.paper.bukkit.world.toLocation
import com.tracel.platform.paper.listener.support.drop.TrackedDrops
import org.bukkit.block.Block
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack

internal open class StackGoods(protected val stack: ItemStack) : Goods {
    override val key: ItemKey = stack.toItemKey()
    override val count: Long = stack.amount.toLong()

    override fun totals(many: Long) = stack.totalsOf(many)
}

internal class FallenStack(stack: ItemStack, private val drops: TrackedDrops) : StackGoods(stack), Fallen {
    override fun drop(at: Place): HolderId.ItemEntity? {
        val location = at.toLocation() ?: return null
        return drops.drop(stack, location)
    }
}

internal class InventoryStock(override val holder: HolderId, private val inventory: Inventory) : Stock {
    override fun totals() = inventory.toItemTotals()

    override fun slots() =
        if (holder is HolderId.Block || holder is HolderId.Entity) slotsOf(inventory.size, inventory::getItem) else null
}

internal class CargoStock(private val block: Block) : Stock {
    override val holder: HolderId.Block = block.toHolderId()

    override fun totals() = cargo()?.let { cargo -> List(cargo.size, cargo::get).toItemTotals() }.orEmpty()

    override fun slots() = cargo()?.layout()

    private fun cargo() = runCatching { block.cargoSlots() }.getOrNull()
}

internal class BlockChest(
    private val block: Block,
    private val cargo: CargoSlots,
    private val drops: TrackedDrops,
) : PlacedCapture.Chest {
    override val holder: HolderId.Block = block.toHolderId()
    override val remainder: HolderId.Block? = block.otherHalf()

    override fun slots() = cargo.layout()

    override fun unload(): List<Fallen> = cargo.takeAll().map { FallenStack(it, drops) }.also { block.resyncCargo() }
}

internal fun ItemStack.goods(): Goods = StackGoods(this)

internal fun Inventory.stock(): Stock? {
    if (this is CraftingInventory || transientInputSlots() != null) return null
    return InventoryStock(toHolderId() ?: return null, this)
}

internal fun CargoSlots.layout(): Map<Int, Pair<ItemKey, Long>> = slotsOf(size, ::get)

private inline fun slotsOf(size: Int, at: (Int) -> ItemStack?): Map<Int, Pair<ItemKey, Long>> = buildMap {
    for (slot in 0..<size) {
        val stack = at(slot) ?: continue
        if (!stack.isEmpty) put(slot, stack.toItemKey() to stack.amount.toLong())
    }
}
