package com.tracel.platform.game.server

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.MenuType
import net.minecraft.world.item.ItemStack

private val SIZES = listOf(
    MenuType.GENERIC_9x1,
    MenuType.GENERIC_9x2,
    MenuType.GENERIC_9x3,
    MenuType.GENERIC_9x4,
    MenuType.GENERIC_9x5,
    MenuType.GENERIC_9x6,
)

private const val PACK_ROWS = 3
private const val PACK = PACK_ROWS * ROW

internal const val ROW: Int = 9

/**
 * A chest of [things] to take from.
 *
 * Every click runs inside [clicking]; without it there is only something to look at.
 */
internal class Showcase(
    id: Int,
    private val viewer: Inventory,
    private val things: SimpleContainer,
    private val open: Int,
    private val clicking: ((click: () -> Unit) -> Unit)?,
) : ChestMenu(SIZES[things.containerSize / ROW - 1], id, viewer, things, things.containerSize / ROW) {
    private val size = things.containerSize
    private val copied = if (things is Belongings) null else List(size) { things.getItem(it).copy() }

    override fun clicked(slot: Int, button: Int, input: ContainerInput, player: Player) {
        if (clicking == null || !things.stillValid(player)) return
        if (slot !in 0 until size || allows(slot, button, input, player)) clicking { super.clicked(slot, button, input, player) }
    }

    override fun quickMoveStack(player: Player, slot: Int): ItemStack {
        if (things is Belongings && things.source === viewer) return ItemStack.EMPTY
        if (slot < size) return super.quickMoveStack(player, slot)
        val from = slots[slot]
        val stack = from.item
        val room = minOf(stack.count, roomFor(stack))
        val moving = stack.copyWithCount(room)
        if (room <= 0 || !moveItemStackTo(moving, 0, open, false)) return ItemStack.EMPTY
        stack.shrink(room - moving.count)
        if (stack.isEmpty) from.setByPlayer(ItemStack.EMPTY) else from.setChanged()
        return ItemStack.EMPTY
    }

    private fun allows(slot: Int, button: Int, input: ContainerInput, player: Player): Boolean = when (input) {
        ContainerInput.THROW -> false
        ContainerInput.PICKUP -> accepts(slot, carried)
        ContainerInput.SWAP -> accepts(slot, player.inventory.getItem(button))
        ContainerInput.QUICK_CRAFT -> accepts(slot, carried)
        else -> true
    }

    private fun accepts(slot: Int, stack: ItemStack) = stack.isEmpty || slot < open && stack.count <= roomFor(stack)

    private fun roomFor(stack: ItemStack): Int {
        if (copied == null) return stack.count
        fun Iterable<ItemStack>.like() = filter { ItemStack.isSameItemSameComponents(it, stack) }.sumOf { it.count }
        return copied.like() - (0..<size).map(things::getItem).like()
    }
}

/**
 * What [owner] has on them, or in their ender chest if [stash], as it is at any moment
 * while [reachable].
 *
 * Their pack comes first and the hotbar under it, as they see it.
 */
internal class Belongings(
    owner: ServerPlayer,
    stash: Boolean,
    private val reachable: () -> Boolean,
) : SimpleContainer(if (stash) PACK else owner.rowsOnThem * ROW) {
    val source = if (stash) owner.enderChestInventory else owner.inventory
    val open: Int = if (stash) PACK else Inventory.INVENTORY_SIZE

    private val places = if (stash) (0..<PACK).toList() else placesOnThem

    override fun getItem(slot: Int): ItemStack = at(slot)?.let(source::getItem) ?: ItemStack.EMPTY

    override fun removeItem(slot: Int, count: Int): ItemStack = at(slot)?.let { source.removeItem(it, count) } ?: ItemStack.EMPTY

    override fun removeItemNoUpdate(slot: Int): ItemStack = at(slot)?.let(source::removeItemNoUpdate) ?: ItemStack.EMPTY

    override fun isEmpty(): Boolean = (0..<containerSize).all { getItem(it).isEmpty }

    override fun setChanged(): Unit = source.setChanged()

    override fun stillValid(player: Player): Boolean = reachable()

    override fun setItem(slot: Int, stack: ItemStack) {
        at(slot)?.let { source.setItem(it, stack) }
    }

    private fun at(slot: Int) = places.getOrNull(slot)?.takeIf { reachable() }
}

private val worn = (Inventory.INVENTORY_SIZE..<Inventory.SLOT_OFFHAND).reversed() + Inventory.SLOT_OFFHAND

private val placesOnThem = (ROW..<Inventory.INVENTORY_SIZE) + (0..<ROW) + worn

private val ServerPlayer.rowsOnThem: Int
    get() = if (worn.all { inventory.getItem(it).isEmpty }) PACK_ROWS + 1 else PACK_ROWS + 2
