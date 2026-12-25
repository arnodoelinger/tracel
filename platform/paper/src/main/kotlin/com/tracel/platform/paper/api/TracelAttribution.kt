package com.tracel.platform.paper.api

import com.tracel.api.actor.Actor
import com.tracel.api.item.GameItem
import com.tracel.api.paper.stack
import com.tracel.api.result.Res
import com.tracel.api.result.getOrElse
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import com.tracel.api.write.Attribution
import com.tracel.api.write.QuietWrites
import com.tracel.api.write.WriteError
import com.tracel.engine.capture.Deed
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescue
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.event.ActorEvent
import com.tracel.engine.model.event.EventKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.store.Counters
import com.tracel.engine.store.EventLog
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.scheduler.TracelSchedulers
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.shadow.UnseenChanges
import com.tracel.platform.paper.capture.MaterialCapture
import com.tracel.platform.paper.capture.PendingCaptures
import com.tracel.platform.paper.capture.ShapeCapture
import com.tracel.platform.paper.features.history.ActorHolders
import com.tracel.platform.paper.features.history.ApiConversions
import org.bukkit.Bukkit
import org.bukkit.block.data.BlockData
import java.util.*
import kotlinx.coroutines.withContext

/**
 * [Attribution] for one plugin: every write changes the world and books it in the same step,
 * with [CauseKind.PLUGIN] as the cause and [signer] as whoever did it when nobody
 * else is named.
 */
internal class TracelAttribution(
    private val schedulers: TracelSchedulers,
    private val counters: Counters,
    private val events: EventLog,
    private val selfManagedWorld: SelfManagedWorldGuard,
    private val pending: PendingCaptures,
    private val shape: ShapeCapture,
    private val material: MaterialCapture,
    private val signer: String,
    private val alive: () -> Boolean,
) : Attribution {
    override suspend fun BlockPlace.set(state: String, by: Actor?): Res<Unit, WriteError> {
        if (!alive()) return Res.Err(WriteError.Revoked)
        val causedBy = holderOf(by).getOrElse { return Res.Err(it) }
        val world = Bukkit.getWorld(world) ?: return Res.Err(WriteError.Unloaded(this))
        val wanted = parsed(state) ?: return Res.Err(WriteError.Unsupported("There is no block $state."))
        val at = ApiConversions.pos(this)
        return guarded {
            withContext(schedulers.region(HolderId.Block(at))) {
                val block = world.getBlockAt(x, y, z)
                val wasAir = block.type.isAir
                val before = block.toShape()
                selfManagedWorld.whileRestoring { block.setBlockData(wanted, true) }
                val action = when {
                    block.type.isAir -> ActionKind.BLOCK_BREAK
                    wasAir -> ActionKind.BLOCK_PLACE
                    else -> ActionKind.BLOCK_CHANGE
                }
                shape.edit(block, before, block.toShape(), action, CauseKind.PLUGIN, causedBy)
                Res.Ok(Unit)
            }
        }
    }

    override suspend fun give(player: UUID, item: GameItem, by: Actor?): Res<Int, WriteError> {
        if (!alive()) return Res.Err(WriteError.Revoked)
        val receiver = Bukkit.getPlayer(player) ?: return Res.Err(WriteError.Offline)
        val causedBy = holderOf(by).getOrElse { return Res.Err(it) }
        val given = item.stack.clone()
        if (given.isEmpty) return Res.Ok(0)
        return guarded {
            withContext(schedulers.entity(player)) {
                if (!receiver.isOnline) return@withContext Res.Err(WriteError.Offline)
                val key = given.toItemKey()
                val asked = given.amount
                val left = receiver.inventory.addItem(given).values.sumOf { it.amount }
                val put = (asked - left).toLong()
                if (put > 0) {
                    val holder = HolderId.Player(player)
                    material.adjust(holder, key, put)
                    val flow = Flow(key, Quantity(put), HolderId.Source(SourceKind.PLUGIN), holder, FlowKind.MINT)
                    material.book(Deed(CauseKind.PLUGIN, causedBy, receiver.toBlockPos()), listOf(flow))
                }
                Res.Ok(left)
            }
        }
    }

    override suspend fun record(
        name: NamespacedName,
        by: Actor?,
        at: BlockPlace?,
        text: String?,
    ): Res<Unit, WriteError> {
        if (!alive()) return Res.Err(WriteError.Revoked)
        val causedBy = holderOf(by).getOrElse { return Res.Err(it) }
        val millis = System.currentTimeMillis()
        return guarded {
            pending.owe().run {
                events.append(
                    ActorEvent(
                        counters.nextSeq(), EventKind.CUSTOM, causedBy, millis, at?.let(ApiConversions::pos),
                        ApiConversions.customText(name, text),
                    ),
                )
                Res.Ok(Unit)
            }
        }
    }

    private fun parsed(state: String): BlockData? = try {
        Bukkit.createBlockData(state)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun holderOf(by: Actor?): Res<HolderId, WriteError> = ActorHolders.writer(by, signer)

    private suspend fun <T> guarded(work: suspend () -> Res<T, WriteError>): Res<T, WriteError> =
        rescue({ failure -> Res.Err(WriteError.Failed(failure.messageOrName())) }) { work() }
}

/**
 * [QuietWrites] for one plugin: the same guard a rollback writes behind,
 * so listeners look away.
 */
internal class TracelQuiet(
    private val selfManagedWorld: SelfManagedWorldGuard,
    private val unseen: UnseenChanges?,
    private val alive: () -> Boolean,
) : QuietWrites {
    override fun <T> quietly(action: () -> T): Res<T, WriteError> {
        if (!alive()) return Res.Err(WriteError.Revoked)
        val done = selfManagedWorld.whileRestoring(action)
        unseen?.quiet()
        return Res.Ok(done)
    }
}
