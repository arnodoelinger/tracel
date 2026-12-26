package com.tracel.platform.game.item

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.material.Goods
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.game.cell
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BlockEntity
import com.tracel.engine.model.world.BlockPos as Cell

public open class StackGoods(protected val stack: ItemStack) : Goods {
    override val key: ItemKey = stack.toItemKey()
    override val count: Long = stack.count.toLong()

    override fun totals(many: Long): Map<ItemKey, Long> = HashMap<ItemKey, Long>().also { stack.addTo(it, many) }
}

/**
 * What a block keeps, whatever it is by the time anybody looks.
 *
 * Both halves of a large chest are one.
 */
public class BlockStock(public val level: ServerLevel, public val at: BlockPos) : Stock {
    override val holder: HolderId.Block = level.holderAt(at)
    public val cell: Cell get() = level.cell(at)
    public val tile: BlockEntity? get() = level.getBlockEntity(at)

    override fun totals(): Map<ItemKey, Long> = cargo()?.stacks().orEmpty().totals()

    override fun slots(): Map<Int, Pair<ItemKey, Long>>? = cargo()?.layout()

    private fun cargo() = level.wholeCargoAt(at)
}

/**
 * What an entity carries.
 */
public class EntityStock(private val entity: Entity) : Stock {
    override val holder: HolderId.Entity = HolderId.Entity(entity.uuid)

    override fun totals(): Map<ItemKey, Long> = entity.cargo.totals()

    override fun slots(): Map<Int, Pair<ItemKey, Long>>? = entity.carriedSlots()?.layout()
}

/**
 * Somebody's own inventory, which has no place of its own.
 */
public class CargoStock(override val holder: HolderId, private val cargo: Cargo) : Stock {
    override fun totals(): Map<ItemKey, Long> = cargo.stacks().totals()
}

public fun ItemStack.goods(): Goods = StackGoods(copy())

/**
 * How many of each item these are, with everything inside of them. Slots do not matter.
 */
public fun Iterable<ItemStack>.totals(): Map<ItemKey, Long> = HashMap<ItemKey, Long>().also { totals ->
    for (stack in this) stack.addTo(totals, stack.count.toLong())
}

@Suppress("ReplaceManualRangeWithIndicesCalls")
public fun Cargo.layout(): Map<Int, Pair<ItemKey, Long>> = buildMap {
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

public val ItemStack.carried: List<ItemStack>
    get() = listOfNotNull(get(DataComponents.BUNDLE_CONTENTS)?.items(), get(DataComponents.CHARGED_PROJECTILES)?.items())
        .flatten()
        .map { it.create() }
