package com.tracel.platform.common.rollback.items

import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult
import com.tracel.engine.model.rollback.Spill
import com.tracel.engine.rollback.material.delivery.DeliveryQueue
import com.tracel.engine.rollback.material.delivery.PendingDeliveries
import com.tracel.engine.rollback.material.delivery.PendingWear
import com.tracel.engine.rollback.material.delivery.Round
import com.tracel.platform.common.capture.items.Experience
import com.tracel.platform.common.rollback.structure.place
import com.tracel.platform.common.rollback.world.LivePlayer
import com.tracel.platform.common.server.game
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.logging.Logger

/**
 * Pockets and ender chests of players: at once if they are here, on their next login if not.
 */
internal class Deliveries(
    private val restorer: MaterialRestorer,
    private val scope: CoroutineScope,
    private val queue: DeliveryQueue,
    private val owed: PendingDeliveries,
    private val wear: PendingWear,
) {
    private val logger = Logger.getLogger(Deliveries::class.java.name)

    // A failure in between leaves the round begun: nobody can tell how much of it went through
    suspend fun apply(
        holder: HolderId,
        uuid: UUID,
        stash: Boolean,
        deltas: Map<ItemKey, Long>,
        round: Round,
        exchange: Exchange,
        sink: MutableCollection<Spill>,
    ): ApplyResult {
        restorer.handouts.begin(round, holder)
        val result = withContext(restorer.schedulers.entity(uuid)) {
            val player = restorer.server.player(uuid)
            when {
                !stash && player?.isDead == true && deltas.values.all { it < 0L } ->
                    ApplyResult.Failed("player is dead: what they carried is on the ground, so nothing was taken")
                player == null || !stash && player.isDead -> null
                else -> move(holder, player, stash, deltas, exchange, sink)
            }
        }
        if (result != null) restorer.handouts.done(round, holder)
        else enqueue(holder, uuid, stash, deltas, round, exchange)
        return result
            ?: ApplyResult.Queued("player is offline - ${deltas.size} item key(s) queued for delivery on next login")
    }

    private fun move(
        holder: HolderId,
        player: LivePlayer,
        stash: Boolean,
        deltas: Map<ItemKey, Long>,
        exchange: Exchange,
        sink: MutableCollection<Spill>,
    ): ApplyResult {
        val moves = Moves()
        if (stash) exchange.move(player.stash, deltas, moves) else intoPockets(player, deltas, exchange, moves)
        settle(holder, player, stash, moves, sink)
        player.save()
        return moves.failure() ?: ApplyResult.Ok
    }

    private suspend fun enqueue(
        holder: HolderId,
        uuid: UUID,
        stash: Boolean,
        deltas: Map<ItemKey, Long>,
        round: Round,
        exchange: Exchange,
    ) {
        val kept = deltas.filterValues { it > 0L }
            .mapValues { [key, delta] -> exchange.worn.next(key, delta).map(Stack::form) }.filterValues { it.isNotEmpty() }
        restorer.unit.atomically {
            wear.keepAll(uuid, kept)
            owed.enqueueAll(uuid, deltas, round.job, System.currentTimeMillis(), stash)
            restorer.handouts.done(round, holder)
        }
        // They may have come back meanwhile
        if (restorer.server.player(uuid)?.isDead == false) scope.launch { deliver(uuid) }
    }

    /**
     * Hands [uuid] whatever was queued for them.
     *
     * Claims the queue before touching the inventory, so a failed write can
     * requeue instead of losing the claim.
     */
    suspend fun deliver(uuid: UUID) {
        val claimed = queue.claim(uuid)
        val things = claimed.owed.filterNot { it.stash }.associate { it.itemKey to it.delta }
        val stashed = claimed.owed.filter { it.stash }.associate { it.itemKey to it.delta }
        if (claimed.owed.isEmpty()) return
        val sink = ConcurrentLinkedQueue<Spill>()
        val exchange = Exchange(restorer.server, restorer.forms(mapOf(HolderId.Player(uuid) to things + stashed)))
        for ([key, forms] in claimed.wear) for (form in forms) {
            runCatching { restorer.server.stack(form) }.getOrNull()?.let(exchange.worn::took)
                ?: logger.warning("A worn ${key.material} kept for $uuid could not be read back. It comes back new.")
        }
        val name = rescueAll({ failure ->
            queue.requeue(uuid, claimed)
            logger.failed("Queued material for $uuid could not be delivered and was queued again", failure)
            null
        }) {
            withContext(restorer.schedulers.entity(uuid)) { hand(uuid, things, stashed, exchange, sink) }
                ?: queue.requeue(uuid, claimed).let { null }
        } ?: return
        restorer.record(sink)
        queue.rewearDelivered(uuid, name, claimed)
    }

    private fun hand(
        uuid: UUID,
        things: Map<ItemKey, Long>,
        stashed: Map<ItemKey, Long>,
        exchange: Exchange,
        sink: MutableCollection<Spill>,
    ): String? {
        val player = restorer.server.player(uuid)?.takeUnless { it.isDead } ?: return null
        val moves = Moves()
        intoPockets(player, things, exchange, moves)
        settle(HolderId.Player(uuid), player, stash = false, moves, sink)
        val stash = Moves()
        exchange.move(player.stash, stashed, stash)
        if (stashed.isNotEmpty()) settle(HolderId.PlayerStash(uuid), player, stash = true, stash, sink)
        player.save()
        listOfNotNull(moves.reason, stash.reason).takeIf { it.isNotEmpty() }?.let {
            logger.warning("Delivering queued material to $uuid was incomplete (${it.joinToString("; ")}).")
        }
        return game.playerName(uuid) ?: uuid.toString()
    }

    private fun intoPockets(player: LivePlayer, deltas: Map<ItemKey, Long>, exchange: Exchange, moves: Moves) {
        deltas[Experience.KEY]?.let { moves.short(Experience.KEY, player.addExperience(it)) }
        exchange.move(checkNotNull(player.slots), deltas - Experience.KEY, moves)
        for (hand in player.hands) exchange.takeOwed(hand, moves)
    }

    // Full pockets on login are ordinary: spill it all
    private fun settle(holder: HolderId, player: LivePlayer, stash: Boolean, moves: Moves, sink: MutableCollection<Spill>) {
        player.showSlots()
        restorer.spills.spill(holder, moves, player.world, player.place, sink)
        restorer.differ.rebaseline(holder, (if (stash) player.stash.all().values else player.carried()).totals())
    }
}
