package com.tracel.platform.common.capture.material

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.holder.carriesCoordinates
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.material.flow.ignoranceIsPermanent
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

private const val OWED_MILLIS = 1_000L

private const val DEATH_READ_QUIET_MILLIS = 1_000L

private val COMMAND_SOURCE = HolderId.Source(SourceKind.COMMAND)
private val COMMAND_SINK = HolderId.Sink(SinkKind.COMMAND)

/**
 * The inventory reads players have coming: at most one per player per tick, however
 * many clicks asked for it.
 *
 * A read waits while a craft is still owed, and is dropped for a player who just died.
 */
public class InventoryReads internal constructor(
    private val differ: SnapshotDiffer,
    private val ledger: LotLedger,
    private val recorder: Recorder,
    private val commits: CommitQueue,
    private val layouts: SlotLayouts,
    private val capture: MaterialCapture,
) {
    private val inventoryQueued = ConcurrentHashMap.newKeySet<UUID>()
    private val pendingInventories = ConcurrentHashMap<UUID, ConcurrentLinkedQueue<Stock>>()
    private val waiting = ConcurrentHashMap<UUID, Pockets>()
    private val pendingReconcileCause = ConcurrentHashMap<UUID, CauseKind>()
    private val pendingRebaseline = ConcurrentHashMap.newKeySet<UUID>()
    private val diedAt = ConcurrentHashMap<UUID, Long>()
    private val craftsOwed = ConcurrentHashMap<UUID, Long>()
    private val readsOwed = ConcurrentHashMap<UUID, Long>()

    /**
     * Reads [player] and these [stocks] in a tick: one read per player per tick.
     */
    public fun scheduleReconcile(
        player: Pockets,
        stocks: Collection<Stock> = emptyList(),
        cause: CauseKind = CauseKind.PLAYER_ACTION,
    ) {
        pendingInventories.getOrPut(player.uuid) { ConcurrentLinkedQueue() }.addAll(stocks)
        val _ = pendingReconcileCause.merge(player.uuid, cause) { before, now ->
            if (now == CauseKind.PLAYER_ACTION) before else now
        }
        armInventoryRead(player)
    }

    /**
     * Updates the timestamp for when a craft is owed to a specific [player].
     */
    public fun craftOwed(player: UUID) {
        craftsOwed[player] = System.currentTimeMillis()
    }

    /**
     * Removes the specified [player] from the list of players who are owed crafts.
     */
    public fun craftBooked(player: UUID) {
        craftsOwed.remove(player)
    }

    /**
     * What [player] holds will be read together with what they gave it to: read alone before that,
     * it would be gone for nothing.
     */
    public fun readOwed(player: UUID) {
        readsOwed[player] = System.currentTimeMillis()
    }

    /**
     * [player] just died: the reads their death queued would book the dropped pockets as burned.
     */
    public fun died(player: UUID) {
        diedAt[player] = System.currentTimeMillis()
        pendingInventories.remove(player)
    }

    /**
     * [player] is back from death: empty pockets until the queued delivery lands, a read now
     * burns what it owes.
     */
    public fun respawned(player: UUID): Unit = died(player)

    /**
     * Whether a queued click read will diff [holder]: it accounts for what the click moved
     * in or out of it.
     */
    public fun reconcilePending(holder: HolderId): Boolean =
        pendingInventories.values.any { queue -> queue.any { it.holder == holder } }

    /**
     * Whoever just put something into [holder] is read now: a moment later [holder] uses
     * some of it up.
     */
    public fun settle(holder: HolderId) {
        for ([id, queue] in pendingInventories) {
            if (queue.any { it.holder == holder }) waiting[id]?.let(::flushInventoryRead)
        }
    }

    /**
     * Snapshot without booking a transaction.
     */
    public fun scheduleRebaseline(player: Pockets) {
        pendingRebaseline.add(player.uuid)
        armInventoryRead(player)
    }

    /**
     * What [player] holds is what it should be: nothing to book.
     */
    public fun rebaseline(player: Pockets): Unit = differ.rebaseline(player.holder, player.totals())

    /**
     * Compares [player], [stocks] and the pockets of an[other] player with what they were and books
     * the difference. A [command] takes the blame if there was one, nobody does if [anonymous].
     */
    @RunsOn(ThreadContext.REGION)
    public fun reconcile(
        player: Pockets,
        stocks: Collection<Stock> = emptyList(),
        cause: CauseKind = CauseKind.PLAYER_ACTION,
        anonymous: Boolean = false,
        command: CommandRun? = null,
        other: Pockets? = null,
    ) {
        val owed = readsOwed[player.uuid]
        val totals = totalsOf(player, other, stocks)
        val at = player.at
        val deed = when {
            command != null -> Deed(command.cause, command.who, at)
            anonymous -> Deed(cause, at = at)
            else -> Deed(cause, player.holder, at)
        }
        suspend fun book(deltas: List<HolderDelta>) {
            when {
                command != null -> commanded(deed, deltas)
                anonymous -> recorder.record(deed, deltas.map { it.copy(fromGap = true) }, ::ignoranceIsPermanent)
                else -> recorder.record(deed, deltas, ::ignoranceIsPermanent)
            }
        }
        if (!totals.keys.all(differ::seeded)) {
            // Until it is booked, a read of the player alone would take their half of it
            commits.committing(deed) {
                try {
                    val deltas = totals.flatMap { [holder, now] -> differ.diff(holder, now) }
                    if (!capture.after(deltas) { book(deltas) }) book(deltas)
                } finally {
                    if (owed != null) readsOwed.remove(player.uuid, owed)
                }
            }
            return
        }
        if (owed != null) readsOwed.remove(player.uuid, owed)
        val deltas = totals.flatMap { [holder, now] -> differ.diffIfSeeded(holder, now).orEmpty() }
        if (deltas.isEmpty()) return
        // A block says where it is by itself
        val placed = command == null && !anonymous && totals.keys.any { it.carriesCoordinates() }
        if (placed) capture.change(Deed(cause, deed.by, millis = deed.millis), deltas)
        else if (!capture.after(deltas) { book(deltas) }) commits.committing(deed) { book(deltas) }
    }

    /**
     * [holder] holds [totals] at this very moment, read on its own region thread.
     */
    public fun reconcile(deed: Deed, holder: HolderId, totals: Map<ItemKey, Long>) {
        val deltas = differ.diffIfSeeded(holder, totals)
        if (deltas != null) capture.change(Deed(deed.cause, deed.by, millis = deed.millis), deltas)
        else commits.committing(deed) { recorder.record(deed, differ.diff(holder, totals)) }
    }

    /**
     * What a command handed out and no pocket took, lying in the world as [holder].
     */
    public fun spilled(deed: Deed, holder: HolderId, totals: Map<ItemKey, Long>): Unit =
        commits.committing(deed) { commanded(deed, totals.map { [key, amount] -> HolderDelta(holder, key, amount) }) }

    private fun ConcurrentHashMap<UUID, Long>.owedNow(player: UUID): Boolean {
        val since = this[player] ?: return false
        if (System.currentTimeMillis() - since < OWED_MILLIS) return true
        remove(player, since)
        return false
    }

    private fun armInventoryRead(player: Pockets) {
        waiting[player.uuid] = player
        if (!inventoryQueued.add(player.uuid)) return
        player.later(
            gone = {
                inventoryQueued.remove(player.uuid)
                waiting.remove(player.uuid)
            },
        ) { flushInventoryRead(player) }
    }

    private fun flushInventoryRead(player: Pockets) {
        val id = player.uuid
        inventoryQueued.remove(id)
        waiting.remove(id)
        if (craftsOwed.owedNow(id) || readsOwed.owedNow(id)) {
            armInventoryRead(player)
            return
        }
        if (pendingRebaseline.remove(id)) {
            if (!player.isLedgered) {
                capture.forget(player.holder)
            } else {
                rebaseline(player)
                player.opened?.let { differ.rebaseline(it.holder, it.totals()) }
            }
        }
        val stocks = pendingInventories.remove(id)?.distinctBy { it.holder }
        val cause = pendingReconcileCause.remove(id) ?: CauseKind.PLAYER_ACTION
        if (player.isDead || System.currentTimeMillis() - (diedAt[id] ?: 0L) < DEATH_READ_QUIET_MILLIS) return
        if (stocks != null && player.isLedgered) reconcile(player, stocks, cause)
    }

    private suspend fun commanded(deed: Deed, deltas: List<HolderDelta>) {
        for ([holder, changes] in deltas.groupBy { it.holder }) {
            val believed = ledger.totalsAt(holder)
            val flows = changes.mapNotNull { [_, key, delta] ->
                if (delta > 0) return@mapNotNull Flow(key, Quantity(delta), COMMAND_SOURCE, holder, FlowKind.MINT)
                val lost = minOf(-delta, believed[key]?.raw ?: 0L)
                if (lost > 0) Flow(key, Quantity(lost), holder, COMMAND_SINK, FlowKind.BURN) else null
            }
            recorder.book(deed, flows)
        }
    }

    private fun totalsOf(player: Pockets, other: Pockets?, stocks: Collection<Stock>): Map<HolderId, Map<ItemKey, Long>> = buildMap {
        put(player.holder, player.totals())
        if (other != null) put(other.holder, other.totals())
        for (stock in stocks) {
            val holder = stock.holder
            if (holder is HolderId.Player) continue
            stock.slots()?.let { layouts.capture(holder, it) }
            put(holder, stock.totals())
        }
    }
}
