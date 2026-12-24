package com.tracel.platform.paper.capture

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
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.command.CommandRun
import com.tracel.platform.paper.bukkit.item.heldTotals
import com.tracel.platform.paper.bukkit.item.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.bukkit.item.transientInputs
import com.tracel.platform.paper.bukkit.item.withCursor
import com.tracel.platform.paper.listener.support.flow.ignoranceIsPermanent
import com.tracel.platform.paper.listener.support.flow.isLedgeredHolder
import org.bukkit.entity.Player
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.Inventory
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

private const val CRAFT_OWED_MILLIS = 1_000L

const val DEATH_READ_QUIET_MILLIS = 1_000L

private val COMMAND_SOURCE = HolderId.Source(SourceKind.COMMAND)
private val COMMAND_SINK = HolderId.Sink(SinkKind.COMMAND)

/**
 * The inventory reads players have coming: at most one per player per tick, however many clicks asked for it.
 *
 * A read waits while a craft is still owed, and is dropped for a player who just died.
 */
internal class InventoryReads(
    private val differ: SnapshotDiffer,
    private val pending: PendingCaptures,
    private val ledger: LotLedger,
    private val recorder: Recorder,
    private val commits: CommitQueue,
    private val layouts: SlotLayouts,
    private val capture: MaterialCapture,
) {
    private val inventoryQueued = ConcurrentHashMap.newKeySet<UUID>()
    private val pendingInventories = ConcurrentHashMap<UUID, ConcurrentLinkedQueue<Inventory>>()
    private val pendingReconcileCause = ConcurrentHashMap<UUID, CauseKind>()
    private val pendingRebaseline = ConcurrentHashMap.newKeySet<UUID>()
    private val diedAt = ConcurrentHashMap<UUID, Long>()
    private val craftsOwed = ConcurrentHashMap<UUID, Long>()

    /**
     * One inventory read per player per tick.
     */
    fun scheduleReconcile(
        player: Player,
        inventories: Collection<Inventory> = listOf(player.inventory),
        cause: CauseKind = CauseKind.PLAYER_ACTION,
    ) {
        pendingInventories.getOrPut(player.uniqueId) { ConcurrentLinkedQueue() }.addAll(inventories)
        pendingReconcileCause[player.uniqueId] = cause
        armInventoryRead(player)
    }

    /**
     * Updates the timestamp for when a craft is owed to a specific [player].
     */
    fun craftOwed(player: UUID) {
        craftsOwed[player] = System.currentTimeMillis()
    }

    /**
     * Removes the specified [player] from the list of players who are owed crafts.
     */
    fun craftBooked(player: UUID) {
        craftsOwed.remove(player)
    }

    /**
     * [player] just died: the reads their death queued would book the dropped pockets as burned.
     */
    fun died(player: UUID) {
        diedAt[player] = System.currentTimeMillis()
        pendingInventories.remove(player)
    }

    /**
     * [player] is back from death: empty pockets until the queued delivery lands, a read now burns what it owes.
     */
    fun respawned(player: UUID) = died(player)

    /**
     * Whether a queued click read will diff [holder]: it accounts for what the click moved in or out of it.
     */
    fun reconcilePending(holder: HolderId): Boolean =
        pendingInventories.values.any { queue -> queue.any { it.toHolderId() == holder } }

    /**
     * Snapshot without booking a transaction.
     */
    fun scheduleRebaseline(player: Player) {
        pendingRebaseline.add(player.uniqueId)
        armInventoryRead(player)
    }

    /**
     * What [player] holds is what it should be: nothing to book.
     */
    fun rebaseline(player: Player) = differ.rebaseline(HolderId.Player(player.uniqueId), player.heldTotals())

    /**
     * Compares [inventories] and [extra] with what they were and books the difference. A [command] takes the blame
     * if there was one, nobody does if [anonymous].
     */
    @RunsOn(ThreadContext.REGION)
    fun reconcile(
        inventories: List<Inventory>,
        player: Player,
        cause: CauseKind = CauseKind.PLAYER_ACTION,
        extra: Map<HolderId, Map<ItemKey, Long>> = emptyMap(),
        anonymous: Boolean = false,
        command: CommandRun? = null,
    ) {
        val totals = totalsOf(player, inventories, extra)
        val at = player.toBlockPos()
        val deed = when {
            command != null -> Deed(command.cause, command.who, at)
            anonymous -> Deed(cause, at = at)
            else -> Deed(cause, HolderId.Player(player.uniqueId), at)
        }
        suspend fun book(deltas: List<HolderDelta>) {
            when {
                command != null -> commanded(deed, deltas)
                anonymous -> recorder.record(deed, deltas.map { it.copy(fromGap = true) }, ::ignoranceIsPermanent)
                else -> recorder.record(deed, deltas, ::ignoranceIsPermanent)
            }
        }
        if (!totals.keys.all(differ::seeded)) {
            commits.committing(deed) { book(totals.flatMap { [holder, now] -> differ.diff(holder, now) }) }
            return
        }
        val deltas = totals.flatMap { [holder, now] -> differ.diffIfSeeded(holder, now).orEmpty() }
        if (deltas.isEmpty()) return
        // A block says where it is by itself
        val placed = command == null && !anonymous && totals.keys.any { it.carriesCoordinates() }
        if (placed) capture.change(Deed(cause, deed.by, millis = deed.millis), deltas)
        else commits.committing(deed) { book(deltas) }
    }

    /**
     * [holder] holds [totals] at this very moment, read on its own region thread.
     */
    fun reconcile(deed: Deed, holder: HolderId, totals: Map<ItemKey, Long>) {
        val deltas = differ.diffIfSeeded(holder, totals)
        if (deltas != null) capture.change(Deed(deed.cause, deed.by, millis = deed.millis), deltas)
        else commits.committing(deed) { recorder.record(deed, differ.diff(holder, totals)) }
    }

    /**
     * What a command handed out and no pocket took, lying in the world as [holder].
     */
    fun spilled(deed: Deed, holder: HolderId, totals: Map<ItemKey, Long>) =
        commits.committing(deed) { commanded(deed, totals.map { [key, amount] -> HolderDelta(holder, key, amount) }) }

    private fun craftOwedNow(player: UUID): Boolean {
        val since = craftsOwed[player] ?: return false
        if (System.currentTimeMillis() - since < CRAFT_OWED_MILLIS) return true
        craftsOwed.remove(player, since)
        return false
    }

    private fun armInventoryRead(player: Player) {
        if (!inventoryQueued.add(player.uniqueId)) return
        pending.later(player, gone = { inventoryQueued.remove(player.uniqueId) }) { flushInventoryRead(player) }
    }

    private fun flushInventoryRead(player: Player) {
        val id = player.uniqueId
        inventoryQueued.remove(id)
        if (craftOwedNow(id)) {
            armInventoryRead(player)
            return
        }
        if (pendingRebaseline.remove(id)) {
            if (!player.isLedgeredHolder()) {
                capture.forget(HolderId.Player(id))
            } else {
                rebaseline(player)
                rebaselineOpenContainer(player)
            }
        }
        val inventories = pendingInventories.remove(id)?.distinct().orEmpty()
        val cause = pendingReconcileCause.remove(id) ?: CauseKind.PLAYER_ACTION
        if (player.isDead || System.currentTimeMillis() - (diedAt[id] ?: 0L) < DEATH_READ_QUIET_MILLIS) return
        if (inventories.isNotEmpty() && player.isLedgeredHolder()) {
            reconcile(inventories, player, cause)
        }
    }

    private fun rebaselineOpenContainer(player: Player) {
        val top = player.openInventory.topInventory
        val holder = top.toHolderId() ?: return
        if (holder is HolderId.Player) return
        differ.rebaseline(holder, top.toItemTotals())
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

    private fun totalsOf(
        player: Player,
        inventories: List<Inventory>,
        extra: Map<HolderId, Map<ItemKey, Long>>,
    ): Map<HolderId, Map<ItemKey, Long>> {
        val me = HolderId.Player(player.uniqueId)
        val skipped = me.takeUnless { player.isLedgeredHolder() }
        val totals = HashMap<HolderId, MutableMap<ItemKey, Long>>()
        fun add(holder: HolderId, items: Map<ItemKey, Long>) {
            if (holder == skipped) return
            val merged = totals.getOrPut(holder) { HashMap() }
            for ([key, qty] in items) merged.merge(key, qty, Long::plus)
        }
        for (inventory in inventories) {
            val transient = inventory.transientInputs()
            if (transient != null) {
                add(me, transient)
                continue
            }
            val holder = inventory.toHolderId() ?: continue
            if (holder is HolderId.Block || holder is HolderId.Entity) layouts.capture(holder, inventory)
            add(holder, (inventory as? CraftingInventory)?.matrix?.toItemTotals() ?: inventory.toItemTotals())
        }
        totals[me]?.let { totals[me] = it.withCursor(player).toMutableMap() }
        for ([holder, items] in extra) add(holder, items)

        // The open grid is in the player's pockets too, unless it was read already
        if (me in totals && inventories.none { it is CraftingInventory && it.toHolderId() == me }) {
            val grid = runCatching { player.openInventory.topInventory as? CraftingInventory }.getOrNull()
            if (grid != null) add(me, grid.matrix.toItemTotals())
        }
        return totals
    }
}
