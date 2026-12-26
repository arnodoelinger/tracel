package com.tracel.platform.fabric.capture.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.capture.material.Goods
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.fabric.capture.Act
import com.tracel.platform.fabric.capture.Acting
import com.tracel.platform.fabric.item.toItemKey
import com.tracel.platform.fabric.server.cell
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BlockEntity
import com.tracel.engine.model.world.BlockPos as Cell

internal open class StackGoods(protected val stack: ItemStack) : Goods {
    override val key: ItemKey = stack.toItemKey()
    override val count: Long = stack.count.toLong()

    override fun totals(many: Long) = HashMap<ItemKey, Long>().also { stack.addTo(it, many) }
}

internal class FallenStack(
    stack: ItemStack,
    private val level: ServerLevel,
    private val drops: OwnDrops,
) : StackGoods(stack), Fallen {
    override fun drop(at: Place): HolderId.ItemEntity = drops.drop(level, stack, at)
}

/**
 * What a block keeps, whatever it is by the time anybody looks.
 *
 * Both halves of a large chest are one.
 */
internal class BlockStock(val level: ServerLevel, val at: BlockPos) : Stock {
    override val holder: HolderId.Block = level.holderAt(at)
    val cell: Cell get() = level.cell(at)
    val tile: BlockEntity? get() = level.getBlockEntity(at)

    override fun totals() = cargo()?.stacks().orEmpty().totals()

    override fun slots() = cargo()?.layout()

    private fun cargo() = level.wholeCargoAt(at)
}

/**
 * What an entity carries.
 */
internal class EntityStock(private val entity: Entity) : Stock {
    override val holder: HolderId.Entity = HolderId.Entity(entity.uuid)

    override fun totals() = entity.cargo.totals()

    override fun slots() = entity.carriedSlots()?.layout()
}

/**
 * Somebody's own inventory, which has no place of its own.
 */
internal class CargoStock(override val holder: HolderId, private val cargo: Cargo) : Stock {
    override fun totals() = cargo.stacks().totals()
}

/**
 * A block with something in it, about to break. Only its own half of a large chest.
 */
internal class BlockChest(
    private val level: ServerLevel,
    private val at: BlockPos,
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

internal fun ItemStack.goods(): Goods = StackGoods(copy())

/**
 * How many of each item these are, with everything inside of them. Slots do not matter.
 */
internal fun Iterable<ItemStack>.totals(): Map<ItemKey, Long> = HashMap<ItemKey, Long>().also { totals ->
    for (stack in this) stack.addTo(totals, stack.count.toLong())
}

@Suppress("ReplaceManualRangeWithIndicesCalls")
internal fun Cargo.layout(): Map<Int, Pair<ItemKey, Long>> = buildMap {
    for (slot in 0..<this@layout.size) {
        val stack = this@layout[slot]
        if (!stack.isEmpty) put(slot, stack.toItemKey() to stack.count.toLong())
    }
}

// A bundle in a bundle counts too
private fun ItemStack.addTo(totals: MutableMap<ItemKey, Long>, many: Long) {
    if (isEmpty || many <= 0L) return
    val _ = totals.merge(toItemKey(), many, Long::plus)
    for (inside in carried) inside.addTo(totals, inside.count * many)
}

internal val ItemStack.carried: List<ItemStack>
    get() = listOfNotNull(get(DataComponents.BUNDLE_CONTENTS)?.items(), get(DataComponents.CHARGED_PROJECTILES)?.items())
        .flatten()
        .map { it.create() }
