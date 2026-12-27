package com.tracel.platform.game.item

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.material.LecternPages
import com.tracel.platform.game.bury
import com.tracel.platform.game.cell
import com.tracel.platform.game.halves
import com.tracel.platform.game.turnTo
import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.CompoundContainer
import net.minecraft.world.Container
import net.minecraft.world.RandomizableContainer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.inventory.PlayerEnderChestContainer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BrushableBlockEntity
import net.minecraft.world.level.block.entity.CampfireBlockEntity
import net.minecraft.world.level.block.entity.LecternBlockEntity
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.level.storage.loot.LootTable
import java.util.*

/**
 * Slots with things in them, whatever they belong to.
 */
public class Cargo(
    public val size: Int,
    private val read: (Int) -> ItemStack,
    private val write: (Int, ItemStack) -> Unit,
) {
    public operator fun get(slot: Int): ItemStack = read(slot)

    public operator fun set(slot: Int, stack: ItemStack): Unit = write(slot, stack)

    public fun stacks(): List<ItemStack> = List(size, read).filter { !it.isEmpty }

    /**
     * Empties every slot and returns what was there.
     */
    public fun takeAll(): List<ItemStack> = buildList {
        for (slot in 0..<this@Cargo.size) {
            val stack = read(slot).copy()
            if (stack.isEmpty) continue
            add(stack)
            write(slot, ItemStack.EMPTY)
        }
    }

    companion {
        public val empty: Cargo = Cargo(0, { ItemStack.EMPTY }) { _, _ -> }
    }
}

/**
 * This container as it is. Loot nobody has rolled yet stays unrolled.
 */
public fun Container.cargo(): Cargo {
    if (this is CompoundContainer) {
        val [left, right] = halves.map { it.cargo() }
        return Cargo(
            size = left.size + right.size,
            read = { if (it < left.size) left[it] else right[it - left.size] },
            write = { slot, stack -> if (slot < left.size) left[slot] = stack else right[slot - left.size] = stack },
        )
    }
    return Cargo(containerSize, { sealed { getItem(it) } }) { slot, stack ->
        if (!stack.isEmpty) loot = null
        sealed { setItem(slot, stack) }
    }
}

private var Container.loot: ResourceKey<LootTable>?
    get() = when (this) {
        is RandomizableContainer -> lootTable
        is ContainerEntity -> containerLootTable
        else -> null
    }
    set(table) = when (this) {
        is RandomizableContainer -> setLootTable(table)
        is ContainerEntity -> containerLootTable = table
        else -> Unit
    }

// The first look into a chest rolls its loot, and that is for whoever opens it
private inline fun <T> Container.sealed(look: () -> T): T {
    val unrolled = loot ?: return look()
    loot = null
    try {
        return look()
    } finally {
        loot = unrolled
    }
}

/**
 * What this block entity keeps, or `null` if it is not for that.
 */
public fun BlockEntity.cargo(): Cargo? = when (this) {
    is Container -> (this as Container).cargo()
    is CampfireBlockEntity -> Cargo(items.size, items::get) { slot, stack ->
        items[slot] = stack
        setChanged()
    }
    is BrushableBlockEntity -> Cargo(1, { item }) { _, stack -> bury(stack) }
    is LecternBlockEntity -> Cargo(1, { book }) { _, stack ->
        val at = (level as? ServerLevel)?.cell(blockPos)
        if (stack.isEmpty && at != null) LecternPages.left(at, page)
        book = stack
        level?.let { LecternBlock.resetBookState(null, it, blockPos, blockState, !stack.isEmpty) }
        // Putting a book in opens it at page one
        if (!stack.isEmpty && at != null) LecternPages.take(at)?.let { turnTo(it) }
    }
    else -> null
}

/**
 * What the block [at] keeps, only its own half if it is a large chest.
 */
public fun ServerLevel.cargoAt(at: BlockPos): Cargo? = getBlockEntity(at)?.cargo()

/**
 * What the block [at] keeps, together with the other half if it has one.
 */
public fun ServerLevel.wholeCargoAt(at: BlockPos): Cargo? {
    val state = getBlockState(at)
    val chest = state.block as? ChestBlock ?: return cargoAt(at)
    return ChestBlock.getContainer(chest, state, this, at, true)?.cargo()
}

/**
 * What the block [at] keeps, its loot rolled if nobody did that yet.
 */
public fun ServerLevel.rolledCargoAt(at: BlockPos, by: Player? = null): Cargo? {
    val tile = getBlockEntity(at) ?: return null
    if (tile is RandomizableContainer) (tile as RandomizableContainer).unpackLootTable(by)
    return tile.cargo()
}

/**
 * The other half of the large chest [at] this place.
 */
public fun ServerLevel.partnerOf(at: BlockPos): BlockPos? {
    val state = getBlockState(at)
    if (state.block !is ChestBlock || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) return null
    return at.relative(ChestBlock.getConnectedDirection(state)).takeIf { !isLoaded(it) || getBlockState(it).block === state.block }
}

/**
 * Whose the things in the block [at] are. Halves of a large chest share the account of the lesser one.
 */
public fun ServerLevel.holderAt(at: BlockPos): HolderId.Block {
    val other = partnerOf(at)?.takeIf { it.x < at.x || it.z < at.z }
    return HolderId.Block(cell(other ?: at))
}

/**
 * Whose the things in this container are. `null` for a grid or an anvil: those are of whoever uses it.
 */
public fun Container.holder(user: UUID? = null): HolderId? = when (this) {
    is Entity -> HolderId.Entity((this as Entity).uuid)
    is PlayerEnderChestContainer -> user?.let(HolderId::PlayerStash)
    else -> at?.let { level?.holderAt(it) }
}

/**
 * The block this container is of.
 */
public val Container.at: BlockPos?
    get() = when (this) {
        is CompoundContainer -> halves.first().at
        is BlockEntity -> (this as BlockEntity).blockPos
        is InBlock -> `tracel$at`()
        else -> null
    }

public val Container.level: ServerLevel?
    get() = when (this) {
        is CompoundContainer -> halves.first().level
        is BlockEntity -> (this as BlockEntity).level
        is InBlock -> `tracel$level`()
        else -> null
    } as? ServerLevel

