package com.tracel.platform.fabric.capture.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.material.LecternPages
import com.tracel.platform.fabric.capture.Acting
import com.tracel.platform.fabric.capture.InBlock
import com.tracel.platform.fabric.mixin.access.CompoundContainerAccess
import com.tracel.platform.fabric.mixin.access.HorseAccess
import com.tracel.platform.fabric.mixin.access.LecternAccess
import com.tracel.platform.fabric.server.cell
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.CompoundContainer
import net.minecraft.world.Container
import net.minecraft.world.RandomizableContainer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse
import net.minecraft.world.entity.animal.equine.AbstractHorse
import net.minecraft.world.entity.animal.golem.CopperGolem
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.npc.InventoryCarrier
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.CampfireBlockEntity
import net.minecraft.world.level.block.entity.LecternBlockEntity
import net.minecraft.world.level.block.state.properties.ChestType
import java.util.*

// A drop chance from here on means somebody gave it that
private const val GIVEN = 1.0f

/**
 * Slots with things in them, whatever they belong to.
 */
internal class Cargo(
    val size: Int,
    private val read: (Int) -> ItemStack,
    private val write: (Int, ItemStack) -> Unit,
) {
    operator fun get(slot: Int): ItemStack = read(slot)

    operator fun set(slot: Int, stack: ItemStack) = write(slot, stack)

    fun stacks(): List<ItemStack> = List(size, read).filter { !it.isEmpty }

    /**
     * Empties every slot and returns what was there.
     */
    fun takeAll(): List<ItemStack> = buildList {
        for (slot in 0..<this@Cargo.size) {
            val stack = read(slot).copy()
            if (stack.isEmpty) continue
            add(stack)
            write(slot, ItemStack.EMPTY)
        }
    }

    companion {
        val EMPTY: Cargo = Cargo(0, { ItemStack.EMPTY }) { _, _ -> }
    }
}

/**
 * This container as it is. Loot nobody has rolled yet stays unrolled.
 */
internal fun Container.cargo(): Cargo =
    if (hasLoot) Cargo.EMPTY else Cargo(containerSize, ::getItem, ::setItem)

private val Container.hasLoot: Boolean
    get() = when (this) {
        is CompoundContainer -> (this as CompoundContainerAccess).run { `tracel$first`().hasLoot || `tracel$second`().hasLoot }
        is RandomizableContainer -> lootTable != null
        is ContainerEntity -> containerLootTable != null
        else -> false
    }

/**
 * What this block entity keeps, or `null` if it is not for that.
 */
internal fun BlockEntity.cargo(): Cargo? = when (this) {
    is Container -> (this as Container).cargo()
    is CampfireBlockEntity -> Cargo(items.size, items::get) { slot, stack ->
        items[slot] = stack
        setChanged()
    }
    is LecternBlockEntity -> Cargo(1, { book }) { _, stack ->
        val at = (level as? ServerLevel)?.cell(blockPos)
        if (stack.isEmpty && at != null) LecternPages.left(at, page)
        setBook(stack)
        level?.let { LecternBlock.resetBookState(null, it, blockPos, blockState, !stack.isEmpty) }
        // Putting a book in opens it at page one
        if (!stack.isEmpty && at != null) LecternPages.take(at)?.let { (this as LecternAccess).`tracel$page`(it) }
    }
    else -> null
}

/**
 * What the block [at] keeps, only its own half if it is a large chest.
 */
internal fun ServerLevel.cargoAt(at: BlockPos): Cargo? = getBlockEntity(at)?.cargo()

/**
 * What the block [at] keeps, together with the other half if it has one.
 */
internal fun ServerLevel.wholeCargoAt(at: BlockPos): Cargo? {
    val state = getBlockState(at)
    val chest = state.block as? ChestBlock ?: return cargoAt(at)
    return ChestBlock.getContainer(chest, state, this, at, true)?.cargo()
}

/**
 * What the block [at] keeps, its loot rolled if nobody did that yet.
 */
internal fun ServerLevel.rolledCargoAt(at: BlockPos): Cargo? {
    val tile = getBlockEntity(at) ?: return null
    if (tile is RandomizableContainer) (tile as RandomizableContainer).unpackLootTable(Acting.player)
    return tile.cargo()
}

/**
 * The other half of the large chest [at] this place.
 */
internal fun ServerLevel.partnerOf(at: BlockPos): BlockPos? {
    val state = getBlockState(at)
    if (state.block !is ChestBlock || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) return null
    return at.relative(ChestBlock.getConnectedDirection(state)).takeIf { !isLoaded(it) || getBlockState(it).block === state.block }
}

/**
 * Whose the things in the block [at] are. Halves of a large chest share the account of the lesser one.
 */
internal fun ServerLevel.holderAt(at: BlockPos): HolderId.Block {
    val other = partnerOf(at)?.takeIf { it.x < at.x || it.z < at.z }
    return HolderId.Block(cell(other ?: at))
}

/**
 * Whose the things in this container are. `null` for a grid or an anvil: those are of whoever uses it.
 */
internal fun Container.holder(user: UUID? = null): HolderId? = when (this) {
    is Entity -> HolderId.Entity((this as Entity).uuid)
    is PlayerEnderChestContainer -> user?.let(HolderId::PlayerStash)
    else -> at?.let { level?.holderAt(it) }
}

/**
 * The block this container is of.
 */
internal val Container.at: BlockPos?
    get() = when (this) {
        is CompoundContainer -> first.at
        is BlockEntity -> (this as BlockEntity).blockPos
        is InBlock -> `tracel$at`()
        else -> null
    }

internal val Container.level: ServerLevel?
    get() = when (this) {
        is CompoundContainer -> first.level
        is BlockEntity -> (this as BlockEntity).level
        is InBlock -> `tracel$level`()
        else -> null
    } as? ServerLevel

private val CompoundContainer.first: Container get() = (this as CompoundContainerAccess).`tracel$first`()

/**
 * The inventory of this entity, without what it wears. `null` if it has none.
 */
internal fun Entity.carriedSlots(): Cargo? = when (this) {
    is ContainerEntity -> (this as Container).cargo()
    is AbstractHorse -> {
        val worn = worn(listOf(EquipmentSlot.SADDLE, EquipmentSlot.BODY))
        val packed = (this as HorseAccess).`tracel$inventory`()
        Cargo(
            size = worn.size + packed.containerSize,
            read = { if (it < worn.size) worn[it] else packed.getItem(it - worn.size) },
            write = { slot, stack -> if (slot < worn.size) worn[slot] = stack else packed.setItem(slot - worn.size, stack) },
        )
    }
    is InventoryCarrier -> inventory.cargo()
    else -> null
}

/**
 * Everything the ledger keeps for this entity.
 */
internal val Entity.cargo: List<ItemStack>
    get() = surfaces().flatMap { it.stacks() } + strappedChest()

/**
 * Whether this can carry anything at all.
 */
internal val Entity.canCarry: Boolean get() = this is Mob || this is ArmorStand || this is ItemFrame || this is ContainerEntity

/**
 * Takes everything off this entity.
 */
internal fun Entity.takeCargo(): List<ItemStack> {
    if (this is ContainerEntity) unpackChestVehicleLootTable(Acting.player)
    val chest = strappedChest()
    val taken = surfaces().flatMap { it.takeAll() }
    if (chest.isNotEmpty()) (this as AbstractChestedHorse).setChest(false)
    return taken + chest
}

private fun Entity.surfaces(): List<Cargo> = listOfNotNull(
    carriedSlots(),
    when (this) {
        is ItemFrame -> Cargo(1, { item }) { _, stack -> setItem(stack, false) }
        is ArmorStand -> worn(EquipmentSlot.entries)
        is AbstractHorse -> null
        is Mob -> worn(EquipmentSlot.entries.filter(::wasGiven))
        else -> null
    },
)

private fun LivingEntity.worn(slots: List<EquipmentSlot>) =
    Cargo(slots.size, { getItemBySlot(slots[it]) }) { slot, stack -> setItemSlot(slots[slot], stack) }

/**
 * Whether what this mob wears in the [slot] is somebody's, rather than what it came with.
 */
internal fun Mob.wasGiven(slot: EquipmentSlot): Boolean =
    dropChances.byEquipment(slot) >= GIVEN || this is CopperGolem && slot == EquipmentSlot.MAINHAND

private fun Entity.strappedChest(): List<ItemStack> =
    if (this is AbstractChestedHorse && hasChest()) listOf(ItemStack(Items.CHEST)) else emptyList()
