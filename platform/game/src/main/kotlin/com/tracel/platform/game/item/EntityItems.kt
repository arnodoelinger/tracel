package com.tracel.platform.game.item

import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.items.OrbCapture
import com.tracel.platform.game.origin
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.BlockAttachedEntity
import net.minecraft.world.entity.decoration.HangingEntity
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity
import net.minecraft.world.entity.projectile.ItemSupplier
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.vehicle.VehicleEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/**
 * Whether this leaves itself behind as an item when broken.
 */
public val Entity.dropsSelf: Boolean get() = this is BlockAttachedEntity || this is ArmorStand || this is VehicleEntity

/**
 * The item this is while it does not stand in the world.
 *
 * The game calls both the same, except for what comes in colors: a cushion.
 */
public val Entity.asItem: Item?
    get() = BuiltInRegistries.ITEM.getValue(BuiltInRegistries.ENTITY_TYPE.getKey(type)).takeIf { it !== Items.AIR }
        ?: pickResult?.item?.takeIf { this is BlockAttachedEntity && this !is LeashFenceKnotEntity }

/**
 * What this leaves behind when broken. The game writes its name on it.
 */
public val Entity.leftItem: ItemStack?
    get() = asItem?.let(::ItemStack)?.also { if (this !is HangingEntity) it.set(DataComponents.CUSTOM_NAME, customName) }

public val Entity.ownItem: ItemKey? get() = asItem?.let { ItemStack(it).toItemKey() }

/**
 * The item this flies as. `null` if nobody ever had it: a fireball, a skeleton's arrow.
 */
public val Projectile.thrownItem: ItemKey?
    get() {
        if (if (this is AbstractArrow) pickup != AbstractArrow.Pickup.ALLOWED else asItem == null) return null
        val stack = when (this) {
            is AbstractArrow -> pickupItemStackOrigin
            is ItemSupplier -> item
            else -> null
        }
        return stack?.takeIf { !it.isEmpty }?.toItemKey() ?: ownItem
    }

/**
 * Whether this mob dropped [stack] as something it made, an egg or a scute, not as something it carried.
 */
public fun Entity.made(stack: ItemStack): Boolean =
    this is Mob && carriedSlots() == null && !stack.has(DataComponents.EQUIPPABLE) &&
            !ItemStack.isSameItemSameComponents(mainHandItem, stack)

public val ExperienceOrb.seen: OrbCapture.Orb get() = OrbCapture.Orb(uuid, origin, value.toLong())
