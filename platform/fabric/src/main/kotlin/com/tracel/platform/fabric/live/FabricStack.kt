package com.tracel.platform.fabric.live

import com.tracel.api.fabric.game
import com.tracel.api.fabric.set
import com.tracel.api.item.GameItem
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.fabric.capture.items.carried
import com.tracel.platform.fabric.item.material
import com.tracel.platform.fabric.item.toForm
import com.tracel.platform.fabric.item.toItemKey
import net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS
import net.minecraft.core.component.DataComponents.CHARGED_PROJECTILES
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemStackTemplate
import net.minecraft.world.item.component.BundleContents
import net.minecraft.world.item.component.ChargedProjectiles

/**
 * A stack of the game for a restore.
 */
internal class FabricStack(val item: ItemStack) : Stack {
    override val key: ItemKey by lazy(LazyThreadSafetyMode.NONE) { item.toItemKey() }
    override val count: Int get() = item.count
    override val max: Int get() = item.maxStackSize
    override val name: String get() = item.item.material.substringAfter(':').lowercase()
    override val damage: Int? get() = if (item.isDamageableItem) item.damageValue else null
    override val canCarry: Boolean get() = item.has(BUNDLE_CONTENTS) || item.has(CHARGED_PROJECTILES)
    override val carried: List<Stack> get() = item.carried.map(::FabricStack)
    override val game: GameItem get() = item.game

    override fun of(count: Int): Stack = FabricStack(item.copyWithCount(count))

    override fun worn(damage: Int): Stack = FabricStack(item.copy().apply { damageValue = damage })

    override fun carrying(stacks: List<Stack>): Stack {
        val inside = stacks.map { ItemStackTemplate.fromNonEmptyStack(it.native) }
        val carrier = item.copy()
        val _ = if (carrier.has(BUNDLE_CONTENTS)) carrier.set(BUNDLE_CONTENTS, BundleContents(inside))
        else carrier.set(CHARGED_PROJECTILES, ChargedProjectiles(inside))
        return FabricStack(carrier)
    }

    override fun stacksWith(other: Stack): Boolean = ItemStack.isSameItemSameComponents(item, other.native)

    override fun form(): ByteArray = item.toForm()
}

/**
 * This stack as the game has it, for the world to keep.
 */
internal val Stack?.native: ItemStack get() = (this as FabricStack?)?.item?.copy() ?: ItemStack.EMPTY

internal fun ItemStack.stack(): Stack? = if (isEmpty) null else FabricStack(copy())
