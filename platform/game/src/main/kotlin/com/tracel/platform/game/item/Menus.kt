package com.tracel.platform.game.item

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.game.host
import com.tracel.platform.game.mounted
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.entity.Entity
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.AbstractMountInventoryMenu
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.LecternMenu
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BlockEntity
import java.util.*

// A lectern shows its book in a container that does not say whose it is
private val tiles = Collections.synchronizedMap(WeakHashMap<AbstractContainerMenu, BlockEntity>())

/**
 * This menu shows what [tile] keeps.
 */
public infix fun AbstractContainerMenu.shows(tile: BlockEntity) {
    val _ = tiles.put(this, tile)
}

/**
 * The container they look into, unless it is their own or nobody's.
 */
public val ServerPlayer.openStock: Stock? get() = if (containerMenu === inventoryMenu) null else containerMenu.stockFor(this)

/**
 * Whose things [player] sees in this menu, besides their own. `null` for a grid, an anvil or a trade.
 */
public fun AbstractContainerMenu.stockFor(player: ServerPlayer): Stock? {
    if (this is AbstractMountInventoryMenu) return EntityStock(mounted)
    return slots.firstNotNullOfOrNull { it.container.takeIf { all -> all !== player.inventory }?.stock(player.uuid) }
        ?: tiles[this]?.stock()
}

/**
 * This container as somebody's, `null` if it is nobody's. [user] is who looks at it.
 */
public fun Container.stock(user: UUID? = null): Stock? {
    if (this is Entity) return EntityStock(this)
    return when (val holder = holder(user)) {
        null -> null
        is HolderId.Block -> level?.let { BlockStock(it, at ?: return null) }
        else -> CargoStock(holder, cargo())
    }
}

/**
 * All they hold: pockets, cursor, the open grid and the inputs of an open anvil,
 * loom or trade.
 */
public val ServerPlayer.held: List<ItemStack>
    get() = buildList {
        for (slot in 0..<inventory.containerSize) add(inventory.getItem(slot))
        for (menu in setOf(inventoryMenu, containerMenu)) {
            add(menu.carried)
            for (slot in inputsOf(menu)) if (!slot.item.isEmpty) add(slot.item)
        }
    }

/**
 * Slots of [menu] with their own things in them: a grid, the inputs of an anvil.
 */
public fun ServerPlayer.inputsOf(menu: AbstractContainerMenu): List<Slot> {
    if (host.isDrawn(menu) || menu is ChestMenu || menu is LecternMenu || menu is AbstractMountInventoryMenu || menu in tiles) return emptyList()
    return menu.slots.filter { slot ->
        // What a result slot shows is not made yet
        slot.container !== inventory && slot.container.holder(uuid) == null && (slot.item.isEmpty || slot.mayPlace(slot.item))
    }
}

private fun BlockEntity.stock(): Stock? = (level as? ServerLevel)?.let { BlockStock(it, blockPos) }
