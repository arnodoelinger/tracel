package com.tracel.platform.paper.capture.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.capture.material.Body
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.paper.bukkit.item.heldTotals
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.bukkit.ledger.entity.cargoStacks
import com.tracel.platform.paper.bukkit.ledger.entity.emptyCargo
import com.tracel.platform.paper.bukkit.world.toPlace
import com.tracel.platform.paper.capture.PaperCaptures
import com.tracel.platform.paper.cartridges.entity.dropsSelf
import com.tracel.platform.paper.cartridges.entity.hullItemKey
import com.tracel.platform.paper.listener.support.drop.TrackedDrops
import org.bukkit.GameMode
import org.bukkit.entity.*
import org.bukkit.inventory.InventoryHolder
import java.util.*

private open class EntityBody(private val entity: Entity, private val pending: PaperCaptures) : Body {
    override val uuid: UUID get() = entity.uniqueId
    override val place: Place get() = checkNotNull(entity.location.toPlace())

    override fun later(ticks: Long, gone: () -> Unit, work: () -> Unit) = pending.later(
        entity = entity,
        ticks = ticks,
        gone = gone,
        work = work,
    )
}

private class PlayerPockets(private val player: Player, pending: PaperCaptures) : EntityBody(player, pending), Pockets {
    override val isLedgered: Boolean get() = player.isLedgered
    override val isCreative: Boolean get() = player.gameMode == GameMode.CREATIVE
    override val isDead: Boolean get() = player.isDead
    override val opened: Stock? get() = player.openInventory.topInventory.stock()?.takeIf { it.holder !is HolderId.Player }

    override fun totals(): Map<ItemKey, Long> = player.heldTotals()
}

private class EntityHull(
    private val entity: Entity,
    pending: PaperCaptures,
    private val drops: TrackedDrops,
) : EntityBody(entity, pending), HullCapture.Hull {
    override val item: ItemKey? get() = entity.hullItemKey()
    override val dropsSelf: Boolean get() = entity.dropsSelf()
    override val isTrader: Boolean get() = entity is AbstractVillager
    override val isGone: Boolean get() = !entity.isValid

    override fun cargo(): Map<ItemKey, Long>? =
        if (entity is Player || entity !is Mob && entity !is InventoryHolder && entity !is ItemFrame && entity !is ArmorStand) null
        else entity.cargoStacks().toItemTotals()

    override fun unload(): List<Fallen> = entity.cargoStacks().map { FallenStack(it, drops) }.also { entity.emptyCargo() }
}

internal val Player.isLedgered: Boolean get() = gameMode != GameMode.SPECTATOR

internal fun Player.pockets(pending: PaperCaptures): Pockets = PlayerPockets(this, pending)

internal fun Entity.hull(pending: PaperCaptures, drops: TrackedDrops): HullCapture.Hull = EntityHull(this, pending, drops)
