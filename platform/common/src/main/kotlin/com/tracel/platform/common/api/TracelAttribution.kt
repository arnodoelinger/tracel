package com.tracel.platform.common.api

import com.tracel.api.actor.Actor
import com.tracel.api.item.GameItem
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
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.store.Counters
import com.tracel.engine.store.EventLog
import com.tracel.platform.common.capture.EditBuffer
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.history.ActorHolders
import com.tracel.platform.common.history.ApiConversions
import com.tracel.platform.common.rollback.items.Slots
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.rollback.items.give
import com.tracel.platform.common.rollback.items.totals
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.scheduler.TracelSchedulers
import kotlinx.coroutines.withContext
import java.util.UUID

// What a player has besides armor and the other hand
private const val POCKETS = 36

/**
 * How a change of blocks is written down.
 */
public typealias BlockWriting =
            (action: ActionKind, cause: CauseKind, causedBy: HolderId?, world: WorldId, edits: List<BlockEdit>, epochMillis: Long) -> Unit

/**
 * [Attribution] for one plugin: every write changes the world and books it in the same step,
 * with [CauseKind.PLUGIN] as the cause and [signer] as whoever did it when nobody
 * else is named.
 */
public class TracelAttribution(
    private val server: LiveServer,
    private val schedulers: TracelSchedulers,
    private val counters: Counters,
    private val events: EventLog,
    private val selfManagedWorld: SelfManagedWorldGuard,
    private val pending: PendingCaptures,
    private val blocks: BlockWriting,
    private val material: MaterialCapture,
    private val signer: String,
    private val alive: () -> Boolean,
) : Attribution {
    override suspend fun BlockPlace.set(state: String, by: Actor?): Res<Unit, WriteError> {
        if (!alive()) return Res.Err(WriteError.Revoked)
        val causedBy = holderOf(by).getOrElse { return Res.Err(it) }
        val world = server.world(WorldId(world)) ?: return Res.Err(WriteError.Unloaded(this))
        if (world.stateOf(state) == null) return Res.Err(WriteError.Unsupported("There is no block $state."))
        val at = ApiConversions.pos(this)
        return guarded {
            withContext(schedulers.region(HolderId.Block(at))) {
                val block = world.blockAt(x, y, z)
                val before = block.shape
                selfManagedWorld.whileRestoring { block.put(state, physics = true) }
                val edit = BlockEdit(at, before, block.shape)
                blocks(EditBuffer.actionOf(edit), CauseKind.PLUGIN, causedBy, at.world, listOf(edit), System.currentTimeMillis())
                Res.Ok(Unit)
            }
        }
    }

    override suspend fun give(player: UUID, item: GameItem, by: Actor?): Res<Int, WriteError> {
        if (!alive()) return Res.Err(WriteError.Revoked)
        if (server.player(player) == null) return Res.Err(WriteError.Offline)
        val causedBy = holderOf(by).getOrElse { return Res.Err(it) }
        val given = server.stack(item)
        if (given.count <= 0) return Res.Ok(0)
        return guarded {
            withContext(schedulers.entity(player)) {
                val receiver = server.player(player) ?: return@withContext Res.Err(WriteError.Offline)
                val left = Pockets(checkNotNull(receiver.slots)).give(given, given.count.toLong()).toInt()
                if (left < given.count) {
                    val holder = HolderId.Player(player)
                    val flows = listOf(given.of(given.count - left)).totals().map { [key, many] ->
                        material.adjust(holder, key, many)
                        Flow(key, Quantity(many), HolderId.Source(SourceKind.PLUGIN), holder, FlowKind.MINT)
                    }
                    material.book(Deed(CauseKind.PLUGIN, causedBy, receiver.place.block), flows)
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

    private fun holderOf(by: Actor?): Res<HolderId, WriteError> = ActorHolders.writer(by, signer)

    private suspend fun <T> guarded(work: suspend () -> Res<T, WriteError>): Res<T, WriteError> =
        rescue({ failure -> Res.Err(WriteError.Failed(failure.messageOrName())) }) { work() }

    // Nobody asked to be dressed
    private class Pockets(slots: Slots) : Slots by slots {
        override fun slotsFor(stack: Stack): Iterable<Int> = 0..<POCKETS
    }
}

/**
 * [QuietWrites] for one plugin: the same guard a rollback writes behind,
 * so nothing of it is logged. [done] hears of every one.
 */
public class TracelQuiet(
    private val selfManagedWorld: SelfManagedWorldGuard,
    private val alive: () -> Boolean,
    private val done: () -> Unit = {},
) : QuietWrites {
    override fun <T> quietly(action: () -> T): Res<T, WriteError> {
        if (!alive()) return Res.Err(WriteError.Revoked)
        val result = selfManagedWorld.whileRestoring(action)
        done()
        return Res.Ok(result)
    }
}
