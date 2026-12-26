package com.tracel.platform.paper.bukkit.live

import com.tracel.engine.common.io.orLog
import com.tracel.platform.common.rollback.items.Slots
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.paper.bukkit.item.put
import com.tracel.platform.paper.bukkit.ledger.CargoSlots
import com.tracel.platform.paper.cartridges.entity.MOUNT_STORAGE_FROM
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.registry.RegistryKey
import io.papermc.paper.registry.TypedKey
import org.bukkit.block.BlockState
import org.bukkit.block.BrewingStand
import org.bukkit.block.BrushableBlock
import org.bukkit.block.Campfire
import org.bukkit.block.ChiseledBookshelf
import org.bukkit.block.Crafter
import org.bukkit.block.Furnace
import org.bukkit.block.Jukebox
import org.bukkit.block.Lectern
import org.bukkit.entity.AbstractHorse
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack

private const val SADDLE = 0
private const val ARMOR = 1
private const val POCKETS = 36
private const val GIVEN = 1f

/**
 * An inventory as it is.
 */
internal open class HeldSlots(protected val inventory: Inventory) : Slots {
    override val size: Int get() = inventory.size
    override fun get(slot: Int): Stack? = inventory.getItem(slot).stack()
    override fun set(slot: Int, stack: Stack?) = inventory.put(slot, stack.bukkit)
    override fun limit(slot: Int, stack: Stack): Int = minOf(stack.max, inventory.maxStackSize)
}

/**
 * A block with things in it.
 */
internal class BlockSlots(private val state: BlockState, private val cargo: CargoSlots) : Slots {
    override val size: Int get() = cargo.size
    override fun get(slot: Int): Stack? = cargo.get(slot).stack()
    override fun set(slot: Int, stack: Stack?) = cargo.set(slot, stack.bukkit)

    override fun slotsFor(stack: Stack): Iterable<Int> = when (state) {
        is Furnace -> listOf(furnaceSlot(stack.bukkit))
        is BrewingStand -> brewingSlots(stack.bukkit)
        is Crafter -> (0..<size).filterNot(state::isSlotDisabled)
        else -> super.slotsFor(stack)
    }

    override fun limit(slot: Int, stack: Stack): Int =
        if (state is Jukebox || state is Lectern || state is Campfire || state is ChiseledBookshelf || state is BrushableBlock) 1
        else stack.max
}

/**
 * Some slots of an open menu, or the cursor.
 */
internal class MenuSlots(private val inventory: Inventory, private val slots: IntRange) : Slots {
    override val size: Int get() = slots.count()
    override fun get(slot: Int): Stack? = inventory.getItem(slots.first + slot).stack()
    override fun set(slot: Int, stack: Stack?) = inventory.put(slots.first + slot, stack.bukkit)
}

internal class CursorSlots(private val player: Player) : Slots {
    override val size: Int get() = 1
    override fun get(slot: Int): Stack? = player.itemOnCursor.stack()
    override fun set(slot: Int, stack: Stack?) = player.setItemOnCursor(stack.bukkit)
}

/**
 * Pockets of a player. What is worn goes on first, if nothing is there.
 */
internal class PocketSlots(private val player: Player) : HeldSlots(player.inventory) {
    private val worn = mapOf(
        EquipmentSlot.FEET to POCKETS,
        EquipmentSlot.LEGS to POCKETS + 1,
        EquipmentSlot.CHEST to POCKETS + 2,
        EquipmentSlot.HEAD to POCKETS + 3,
        EquipmentSlot.OFF_HAND to POCKETS + 4,
    )

    override fun slotsFor(stack: Stack): Iterable<Int> {
        val natural = worn[stack.bukkit.wornOn(player)]?.takeIf { stack.max == 1 && this[it] == null }
        return listOfNotNull(natural) + (0..<POCKETS)
    }
}

/**
 * The tack of a mount, then what it carries.
 */
internal class MountSlots(private val mount: AbstractHorse) : HeldSlots(mount.inventory) {
    override fun slotsFor(stack: Stack): Iterable<Int> {
        val natural = when (stack.bukkit.wornOn(mount)) {
            EquipmentSlot.SADDLE -> SADDLE
            EquipmentSlot.BODY -> ARMOR
            else -> null
        }
        return listOfNotNull(natural) + (MOUNT_STORAGE_FROM..<size)
    }

    override fun limit(slot: Int, stack: Stack): Int = if (slot < MOUNT_STORAGE_FROM) 1 else stack.max
}

/**
 * What an armor stand or a mob wears and holds.
 */
internal class WornSlots(private val body: LivingEntity) : Slots {
    private val slots = EquipmentSlot.entries.filter { runCatching { body.canUseEquipmentSlot(it) }.getOrDefault(false) }
    private val worn = checkNotNull(body.equipment)
    override val size: Int get() = slots.size
    override fun get(slot: Int): Stack? = worn.getItem(slots[slot]).stack()

    override fun set(slot: Int, stack: Stack?) {
        worn.put(slots[slot], stack.bukkit)
        if (stack != null && body is Mob) runCatching { worn.setDropChance(slots[slot], GIVEN) }.orLog(Tried.ITEMS)
    }

    override fun slotsFor(stack: Stack): Iterable<Int> {
        val natural = stack.bukkit.wornOn(body)
        val hands = if (body is Mob) listOf(EquipmentSlot.HAND) else listOf(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND)
        return (listOfNotNull(natural) + hands).distinct().map(slots::indexOf).filter { it >= 0 }
    }

    override fun limit(slot: Int, stack: Stack): Int =
        if (body !is Mob || slots[slot] == EquipmentSlot.HAND) stack.max else 1
}

internal class FrameSlots(private val frame: ItemFrame) : Slots {
    override val size: Int get() = 1
    override fun get(slot: Int): Stack? = frame.item.stack()

    // Two arguments: with one it plays the sound of a player, and has been seen to leave a copy on the ground
    override fun set(slot: Int, stack: Stack?) {
        val rotation = frame.rotation
        frame.setItem(stack.bukkit, false)
        if (stack != null) frame.rotation = rotation
    }

    override fun limit(slot: Int, stack: Stack): Int = 1
}

/**
 * Where [body] would wear this, or `null` if nowhere.
 */
@Suppress("UnstableApiUsage")
private fun ItemStack.wornOn(body: LivingEntity): EquipmentSlot? {
    val equippable = getData(DataComponentTypes.EQUIPPABLE) ?: return null
    val allowed = equippable.allowedEntities()
    val fits = allowed == null || TypedKey.create(RegistryKey.ENTITY_TYPE, body.type.key) in allowed
    return equippable.slot().takeIf { fits }
}
