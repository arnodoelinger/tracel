package com.tracel.platform.game.live

import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.rollback.items.Slots
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.game.item.Cargo
import com.tracel.platform.game.item.inputsOf
import com.tracel.platform.game.item.slotFor
import com.tracel.platform.game.item.slotsFor
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.animal.equine.AbstractHorse
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity
import net.minecraft.world.level.block.entity.CrafterBlockEntity

private const val GIVEN = 1f
private val TACK = listOf(EquipmentSlot.SADDLE, EquipmentSlot.BODY)

/**
 * Slots of a player, a block or an entity. [SelfManagedWorldGuard] keeps history from taking
 * what a restore puts there for somebody's doing.
 */
internal open class CargoSlots(private val cargo: Cargo, private val guard: SelfManagedWorldGuard) : Slots {
    override val size: Int get() = cargo.size
    override fun get(slot: Int): Stack? = cargo[slot].stack()
    override fun set(slot: Int, stack: Stack?) = guard.whileRestoring { cargo[slot] = stack.native }
}

/**
 * A block with things in it.
 */
internal class TileSlots(
    private val tile: BlockEntity,
    cargo: Cargo,
    guard: SelfManagedWorldGuard,
) : CargoSlots(cargo, guard) {
    override fun slotsFor(stack: Stack): Iterable<Int> = when (tile) {
        is AbstractFurnaceBlockEntity -> listOf(tile.slotFor(stack.native))
        is BrewingStandBlockEntity -> tile.slotsFor(stack.native)
        is CrafterBlockEntity -> (0..<size).filterNot(tile::isSlotDisabled)
        else -> super.slotsFor(stack)
    }

    override fun limit(slot: Int, stack: Stack): Int = (tile as? Container)?.getMaxStackSize(stack.native) ?: 1
}

/**
 * Pockets of a player. What is worn goes on first, if nothing is there.
 */
internal class PocketSlots(private val player: ServerPlayer, guard: SelfManagedWorldGuard) :
    CargoSlots(player.inventory.pockets(), guard) {
    override fun slotsFor(stack: Stack): Iterable<Int> {
        val natural = stack.native.wornOn(player)
            ?.let { worn -> Inventory.EQUIPMENT_SLOT_MAPPING.int2ObjectEntrySet().firstOrNull { it.value == worn }?.intKey }
            ?.takeIf { stack.max == 1 && it < size && this[it] == null }
        return listOfNotNull(natural) + (0..<Inventory.INVENTORY_SIZE).toList()
    }
}

/**
 * The tack of a mount, then what it carries.
 */
internal class MountSlots(private val mount: AbstractHorse, cargo: Cargo, guard: SelfManagedWorldGuard) : CargoSlots(cargo, guard) {
    override fun slotsFor(stack: Stack): Iterable<Int> {
        val natural = TACK.indexOf(stack.native.wornOn(mount)).takeIf { it >= 0 }
        return listOfNotNull(natural) + (TACK.size..<size).toList()
    }

    override fun limit(slot: Int, stack: Stack): Int = if (slot < TACK.size) 1 else stack.max
}

/**
 * What an armor stand or a mob wears and holds.
 */
internal class WornSlots(private val body: LivingEntity, private val guard: SelfManagedWorldGuard) : Slots {
    private val slots = EquipmentSlot.entries.filter(body::canUseSlot)
    override val size: Int get() = slots.size
    override fun get(slot: Int): Stack? = body.getItemBySlot(slots[slot]).stack()

    override fun set(slot: Int, stack: Stack?) = guard.whileRestoring {
        body.setItemSlot(slots[slot], stack.native)
        if (stack != null && body is Mob) body.setDropChance(slots[slot], GIVEN)
    }

    override fun slotsFor(stack: Stack): Iterable<Int> {
        val hands = if (body is Mob) listOf(EquipmentSlot.MAINHAND) else listOf(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND)
        return (listOfNotNull(stack.native.wornOn(body)) + hands).distinct().map(slots::indexOf).filter { it >= 0 }
    }

    override fun limit(slot: Int, stack: Stack): Int =
        if (body !is Mob || slots[slot] == EquipmentSlot.MAINHAND) stack.max else 1
}

internal class FrameSlots(frame: ItemFrame, guard: SelfManagedWorldGuard) :
    CargoSlots(Cargo(1, { frame.item }) { _, stack -> frame.setItem(stack, false) }, guard) {
    override fun limit(slot: Int, stack: Stack): Int = 1
}

/**
 * What they hold in an open menu: the cursor, a grid, the inputs of an anvil.
 */
internal fun ServerPlayer.menuSlots(guard: SelfManagedWorldGuard): List<Slots> = setOf(inventoryMenu, containerMenu).flatMap { menu ->
    val inputs = inputsOf(menu)
    listOf(
        CargoSlots(Cargo(1, { menu.carried }) { _, stack -> menu.carried = stack }, guard),
        CargoSlots(Cargo(inputs.size, { inputs[it].item }) { slot, stack -> inputs[slot].set(stack) }, guard),
    )
}

private fun Inventory.pockets() = Cargo(Inventory.SLOT_OFFHAND + 1, ::getItem, ::setItem)

/**
 * Where [body] would wear this, or `null` if nowhere.
 */
private fun ItemStack.wornOn(body: LivingEntity): EquipmentSlot? {
    val equippable = get(DataComponents.EQUIPPABLE) ?: return null
    return equippable.slot().takeIf { equippable.canBeEquippedBy(body.typeHolder()) }
}
