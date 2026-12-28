package com.tracel.platform.common.lookup

import com.tracel.engine.ledger.ItemForms
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.capture.CaptureBacklog
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.items.Experience
import com.tracel.platform.common.capture.material.InventoryReads
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.command.inventory.InventoryDesk
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.server.Viewer
import com.tracel.platform.common.server.Viewers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.completeWith
import java.util.*

private val UNSEEN = HolderId.Source(SourceKind.UNTRACKED_GAP)

private const val BATCH = 4_096
private const val ROW = 9
private const val POCKET_ROWS = 4
private const val STASH_ROWS = 3
private const val MAX_ROWS = 6

/**
 * [InventoryDesk] over the ledger: what is there now, with everything that
 * moved since taken back.
 */
public class PlayerInventories(
    private val ledger: LotLedger,
    private val log: TransactionLog,
    private val itemForms: ItemForms,
    private val captures: CaptureBacklog,
    private val server: LiveServer,
    private val viewers: Viewers,
    private val reads: InventoryReads,
    private val logging: (WorldId) -> LoggingSettings,
    private val pocketsOf: (UUID) -> Pockets?,
    private val stashOf: (UUID) -> Stock?,
) : InventoryDesk {
    override suspend fun show(
        caller: Caller,
        title: String,
        player: UUID,
        stash: Boolean,
        millis: Long?,
    ): List<Stack>? {
        val id = caller.uuid
        val viewer = id?.let(viewers::get) ?: return of(player, stash, millis)
        val owner = if (millis == null) viewers[player] else null
        if (owner != null && viewer.now { open(title, owner, stash) { moving(world, id, player, stash, it) } } != false) return null
        val things = of(player, stash, millis)
        val rows = maxOf(if (stash) STASH_ROWS else POCKET_ROWS, (things.size + ROW - 1) / ROW)
        if (things.isEmpty() || rows > MAX_ROWS) return things
        val clicking: ((() -> Unit) -> Unit)? = if (millis == null) null else { take -> taking(viewer.world, id, take) }
        viewer.after(0) {
            viewer.open(
                title = title,
                things = things,
                rows = rows,
                clicking = clicking,
            )
        }
        return null
    }

    private suspend fun of(player: UUID, stash: Boolean, millis: Long?): List<Stack> {
        val holder = if (stash) HolderId.PlayerStash(player) else HolderId.Player(player)
        val _ = captures.flush()
        val now = System.currentTimeMillis()
        val had = ledger.totalsAt(holder).mapValuesTo(HashMap()) { it.value.raw }
        if (millis != null) rewind(had, holder, millis, now)
        return had.filter { [item, count] -> count > 0 && !Experience.isExperience(item) }
            .flatMap { [item, count] -> stacks(item, count) }
            .sortedWith(compareBy<Stack> { it.name }.thenByDescending { it.count })
    }

    private suspend fun rewind(had: MutableMap<ItemKey, Long>, holder: HolderId, since: Long, now: Long) {
        val walk = log.walk(
            LookupFilter(
                holders = setOf(holder),
                since = since + 1,
                until = now,
                bookkeeping = true,
            ),
        )
        var oldest: Transaction? = null
        while (true) {
            val batch = walk.next(BATCH).ifEmpty { break }
            oldest = batch.last()
            for ((val cause, val flows) in batch) {
                if (cause == CauseKind.WEAR) continue
                for ((val itemKey, val quantity, val source, val destination) in flows) {
                    if (source == holder) had.merge(itemKey, quantity.raw, Long::plus)
                    if (destination == holder) had.merge(itemKey, -quantity.raw, Long::plus)
                }
            }
        }
        val seen = oldest?.flows.orEmpty().filter { it.destination == holder && it.source == UNSEEN }
        if (seen.isEmpty() || log.walk(LookupFilter(holders = setOf(holder), until = since, bookkeeping = true)).next(1).isNotEmpty()) return
        for ((val itemKey, val quantity) in seen) had.merge(itemKey, quantity.raw, Long::plus)
    }

    private fun taking(world: WorldId, player: UUID, take: () -> Unit) {
        val pockets = pocketsOf(player)?.takeIf { it.isLedgered && logging(world).items } ?: return take()
        reads.reconcile(pockets, cause = CauseKind.NATURAL, anonymous = true)
        take()
        reads.reconcile(pockets, command = CommandRun.byPlayer(player))
    }

    private fun moving(
        world: WorldId,
        player: UUID,
        owner: UUID,
        stash: Boolean,
        move: () -> Unit,
    ) {
        val pockets = pocketsOf(player)?.takeIf { it.isLedgered && logging(world).items } ?: return move()
        val other = if (stash) null else pocketsOf(owner)?.takeIf { it.isLedgered }
        val stocks = if (stash) listOfNotNull(stashOf(owner)) else emptyList()
        reads.reconcile(
            player = pockets,
            stocks = stocks,
            cause = CauseKind.NATURAL,
            anonymous = true,
            other = other,
        )
        move()
        reads.reconcile(pockets, stocks, other = other)
    }

    private suspend fun <T> Viewer.now(work: Viewer.() -> T): T? {
        val done = CompletableDeferred<T?>()
        after(0, gone = { done.complete(null) }) {
            val _ = done.completeWith(runCatching { work() })
        }
        return done.await()
    }

    private suspend fun stacks(item: ItemKey, count: Long): List<Stack> {
        val form = item.decoration?.let { itemForms.get(it) }
        val one = (if (form == null) server.stack(item) else server.stack(form)) ?: return emptyList()
        val max = one.max.toLong()
        return (0 until count step max).map { one.of(minOf(max, count - it).toInt()) }
    }
}
