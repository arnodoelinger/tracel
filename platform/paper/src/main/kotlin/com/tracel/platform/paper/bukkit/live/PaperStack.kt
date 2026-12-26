package com.tracel.platform.paper.bukkit.live

import com.tracel.api.item.GameItem
import com.tracel.api.paper.game
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.paper.bukkit.item.canCarry
import com.tracel.platform.paper.bukkit.item.carried
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.item.withCarried
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.Damageable

/**
 * A `Bukkit` stack for a restore.
 */
internal class PaperStack(val item: ItemStack) : Stack {
    override val key: ItemKey by lazy(LazyThreadSafetyMode.NONE) { item.toItemKey() }
    override val count: Int get() = item.amount
    override val max: Int get() = item.maxStackSize
    override val name: String get() = item.type.name.lowercase()
    override val damage: Int? get() = if (item.type.maxDurability > 0) (item.itemMeta as? Damageable)?.damage else null
    override val canCarry: Boolean get() = item.canCarry()
    override val carried: List<Stack> get() = item.carried().map(::PaperStack)
    override val game: GameItem get() = item.game
    override fun of(count: Int): Stack = PaperStack(item.asQuantity(count))
    override fun worn(damage: Int): Stack = PaperStack(item.clone().apply { editMeta(Damageable::class.java) { it.damage = damage } })
    override fun carrying(stacks: List<Stack>): Stack = PaperStack(item.clone().withCarried(stacks.map { it.bukkit }))
    override fun stacksWith(other: Stack): Boolean = item.isSimilar(other.bukkit)
    override fun form(): ByteArray = item.serializeAsBytes()
}

/**
 * This stack as `Bukkit` has it, for the world to keep.
 */
internal val Stack?.bukkit: ItemStack get() = (this as PaperStack?)?.item?.clone() ?: ItemStack.empty()

internal fun ItemStack?.stack(): Stack? = if (this == null || isEmpty) null else PaperStack(clone())
