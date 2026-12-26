package com.tracel.platform.paper.capture.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.game.item.BlockStock
import com.tracel.platform.game.item.CargoStock
import com.tracel.platform.game.item.EntityStock
import com.tracel.platform.game.item.cargo
import com.tracel.platform.game.item.stock
import com.tracel.platform.paper.capture.block.toHolderId
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.handle
import org.bukkit.block.Block
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.LecternInventory
import org.bukkit.inventory.MerchantInventory

/**
 * Ledger account that owns this inventory.
 *
 * Player, ender chest, entity cargo, or the block at [Inventory.getLocation].
 * `null` if `Bukkit` has no holder and no location.
 */
fun Inventory.toHolderId(): HolderId? = when (val owner = holder) {
    is Player ->
        if (type == InventoryType.ENDER_CHEST) HolderId.PlayerStash(owner.uniqueId)
        else HolderId.Player(owner.uniqueId)

    is Entity -> HolderId.Entity(owner.uniqueId)
    else -> location?.block?.toHolderId()
}

/**
 * What lies here as somebody's. `null` for a grid, an anvil or a trade: those are of whoever uses it.
 */
internal fun Inventory.stock(): Stock? = when (val owner = holder) {
    is Player ->
        if (type == InventoryType.PLAYER || type == InventoryType.ENDER_CHEST) toHolderId()?.let { CargoStock(it, handle.cargo()) }
        else null

    is Entity -> if (this is MerchantInventory) null else EntityStock(owner.handle)
    // A lectern shows its book in a container that does not say whose it is
    else -> if (this is LecternInventory) location?.block?.stock() else handle.stock()
}

/**
 * What this block keeps, whatever it is by the time anybody looks.
 */
internal fun Block.stock(): BlockStock = BlockStock(world.handle, at)
