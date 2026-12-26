package com.tracel.platform.mod.server.items

import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.capture.material.Body
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.game.item.at
import com.tracel.platform.game.item.canCarry
import com.tracel.platform.game.item.cargo
import com.tracel.platform.game.item.dropsSelf
import com.tracel.platform.game.item.held
import com.tracel.platform.game.item.leftItem
import com.tracel.platform.game.item.openStock
import com.tracel.platform.game.item.takeCargo
import com.tracel.platform.game.item.toItemKey
import com.tracel.platform.game.item.totals
import com.tracel.platform.game.origin
import com.tracel.platform.mod.capture.items.OwnDrops
import com.tracel.platform.mod.watch.Acting
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.npc.villager.AbstractVillager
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

    override fun unload(): List<Fallen> = entity.takeCargo(Acting.player).map { FallenStack(it, level, drops) }
}

/**
 * Whether the ledger keeps an account for them: spectators have none.
 */
internal val ServerPlayer.isLedgered: Boolean get() = !isSpectator
