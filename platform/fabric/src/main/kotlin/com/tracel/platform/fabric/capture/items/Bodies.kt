package com.tracel.platform.fabric.capture.items

import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.capture.material.Body
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.fabric.capture.block.origin
import com.tracel.platform.fabric.item.toItemKey
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.BlockAttachedEntity
import net.minecraft.world.entity.npc.villager.AbstractVillager
import net.minecraft.world.entity.projectile.ItemSupplier
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.vehicle.VehicleEntity
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.*

internal abstract class EntityBody<E : Entity>(private var known: E, private val pending: PendingCaptures) : Body {
    // Whoever respawns is another entity with the same name
    protected abstract val now: E?

    protected val entity: E get() = now?.also { known = it } ?: known

    override val uuid: UUID = known.uuid
    override val place: Place get() = entity.origin

    override fun later(ticks: Long, gone: () -> Unit, work: () -> Unit) =
        pending.later(at, ticks) { if (now == null) gone() else work() }
}

internal class PlayerPockets(player: ServerPlayer, pending: PendingCaptures) :
    EntityBody<ServerPlayer>(player, pending),
    Pockets {
    private val players = player.level().server.playerList

    override val now: ServerPlayer? get() = players.getPlayer(uuid)
    override val isLedgered: Boolean get() = entity.isLedgered
    override val isCreative: Boolean get() = entity.isCreative
    override val isDead: Boolean get() = entity.isDeadOrDying
    override val opened: Stock? get() = entity.openStock

    override fun totals(): Map<ItemKey, Long> = entity.held.totals()
}

internal class EntityHull(entity: Entity, pending: PendingCaptures, private val drops: OwnDrops) :
    EntityBody<Entity>(entity, pending),
    HullCapture.Hull {
    private val level = entity.level() as ServerLevel

    override val now: Entity? get() = level.getEntity(uuid)?.takeIf { !it.isRemoved }
    override val item: ItemKey? get() = entity.leftItem?.toItemKey()
    override val dropsSelf: Boolean get() = entity.dropsSelf
    override val isTrader: Boolean get() = entity is AbstractVillager
    override val isGone: Boolean get() = now == null

    override fun cargo(): Map<ItemKey, Long>? = if (entity.canCarry) entity.cargo.totals() else null

    override fun unload(): List<Fallen> = entity.takeCargo().map { FallenStack(it, level, drops) }
}

/**
 * Whether the ledger keeps an account for them: spectators have none.
 */
internal val ServerPlayer.isLedgered: Boolean get() = !isSpectator

/**
 * Whether this leaves itself behind as an item when broken.
 */
internal val Entity.dropsSelf: Boolean get() = this is BlockAttachedEntity || this is ArmorStand || this is VehicleEntity

/**
 * The item this is while it does not stand in the world. The game calls both the same.
 */
internal val Entity.asItem: Item?
    get() = BuiltInRegistries.ITEM.getValue(BuiltInRegistries.ENTITY_TYPE.getKey(type)).takeIf { it !== Items.AIR }

/**
 * What this leaves behind when broken. The game writes its name on it.
 */
private val Entity.leftItem: ItemStack?
    get() = asItem?.let(::ItemStack)?.also { if (this !is BlockAttachedEntity) it.set(DataComponents.CUSTOM_NAME, customName) }

internal val Entity.ownItem: ItemKey? get() = asItem?.let { ItemStack(it).toItemKey() }

/**
 * The item this flies as. `null` if nobody ever had it: a fireball, a skeleton's arrow.
 */
internal val Projectile.thrownItem: ItemKey?
    get() {
        if (if (this is AbstractArrow) pickup != AbstractArrow.Pickup.ALLOWED else asItem == null) return null
        val stack = when (this) {
            is AbstractArrow -> pickupItemStackOrigin
            is ItemSupplier -> item
            else -> null
        }
        return stack?.takeIf { !it.isEmpty }?.toItemKey() ?: ownItem
    }
