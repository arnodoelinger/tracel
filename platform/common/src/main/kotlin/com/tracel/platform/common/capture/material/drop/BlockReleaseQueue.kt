package com.tracel.platform.common.capture.material.drop

import com.tracel.annotations.Unstable
import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.Then
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.material.flow.flowsFor
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.util.concurrent.RefCount
import kotlinx.coroutines.*
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds

private val logger = Logger.getLogger("com.tracel.BlockReleaseQueue")

/**
 * Batches block empties so claim windows, ledger reads, and vanilla drops become one story.
 *
 * Region thread sees the break; storage has believed stock; vanilla drops a tick later. Open the
 * window first, then mint-then-move unseen material, move claimed drops, burn believed leftovers.
 *
 * Empty drops write nothing.
 */
@Unstable
public class BlockReleaseQueue(
    private val unit: UnitOfWork,
    private val ledger: LotLedger,
    private val blockDrops: BlockDrop,
    private val differ: SnapshotDiffer,
    private val recorder: Recorder,
) {
    private val open = ConcurrentLinkedQueue<Batch>()
    private val waitingOn = ConcurrentHashMap<HolderId, Long>()
    private val windows = ConcurrentHashMap.newKeySet<Long>()
    private val followUps = HashMap<Long, MutableList<suspend () -> Unit>>()
    private val outstanding = RefCount<Long>()

    private class Batch(
        val releases: List<BlockRelease>,
        val tokens: LongArray,
        val deed: Deed,
        val closesAt: Long,
        val after: Long?,
    ) {
        var believed: List<Map<ItemKey, Long>>? = null
    }

    /**
     * Whether no holder waits for anything, so there is nothing to ask [after] about.
     */
    public val isIdle: Boolean get() = waitingOn.isEmpty()

    /**
     * [drop] spawned inside the window [token] belongs to; whatever happens to it waits for that window,
     * and the window waits for its claim ([claimed]) past its time, up to a ceiling: a region at 6 TPS
     * reached the claim after the window had burned the stock and the drop was minted unattributed.
     */
    public fun hold(drop: HolderId, token: Long): Unit = synchronized(followUps) {
        if (token !in windows) return
        waitingOn[drop] = token
        outstanding.hold(token)
    }

    /**
     * The claim [hold] promised for [token] is in.
     */
    public fun claimed(token: Long) {
        outstanding.release(token)
    }

    /**
     * Queues [work], which takes something [from] these holders [to] those, behind the window
     * they wait for. From then on [to] waits for it too.
     *
     * A drop is picked up in a tick or two, long before its window closes. Booked at once,
     * the pickup found no lot, and a block placed right after it was minted out of nowhere.
     *
     * @return `false` when nobody waits and [work] can go straight to the ledger.
     */
    public fun after(from: Collection<HolderId>, to: Collection<HolderId>, work: suspend () -> Unit): Boolean =
        synchronized(followUps) {
            val token = lastAwaited(from) ?: return false
            followUps.getOrPut(token, ::mutableListOf) += work
            for (holder in to) waitingOn.merge(holder, token, ::maxOf)
            true
        }

    /**
     * Region-thread open: the claim window must exist before the next tick's vanilla spawn.
     */
    public fun open(deed: Deed, releases: List<BlockRelease>) {
        if (releases.isEmpty()) return
        val tokens = LongArray(releases.size) { i ->
            (val at, val contents) = releases[i]
            blockDrops.open(at).also { token -> contents?.let { blockDrops.credit(token, it) } }
        }
        windows += tokens.asIterable()
        open += Batch(
            releases = releases,
            tokens = tokens,
            deed = deed,
            closesAt = GameClock.now() + CLAIM_WINDOW_TICKS,
            after = synchronized(followUps) { lastAwaited(releases.map { it.holder }) },
        )
    }

    /**
     * Starts a coroutine, runs `pass()`.
     */
    public fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            delay(TICK_MILLIS.milliseconds)
            runCatching { pass() }.onFailure {
                if (it is CancellationException) {
                    ensureActive()
                }
            }.onFailure {
                logger.log(
                    Level.WARNING,
                    "Block release pass failed (${it.messageOrName()}). The loop continues.",
                    it
                )
            }
        }
    }

    /**
     * Drain the batches already open for a lookup / rollback that must see the drops. Ones opened
     * after the call are not its business: on a live server the queue is never empty.
     */
    public suspend fun flush(timeoutMs: Long = FLUSH_TIMEOUT_MILLIS) {
        val deadline = System.currentTimeMillis() + timeoutMs
        val opened = GameClock.now() + CLAIM_WINDOW_TICKS
        while (true) {
            pass()
            if (open.none { it.closesAt <= opened } || System.currentTimeMillis() >= deadline) return
            delay(FLUSH_POLL_MILLIS.milliseconds)
        }
    }

    /**
     * Credit believed stock into still-open windows, then close those whose claim window has elapsed.
     */
    public suspend fun pass() {
        // What a block holds is not known while something is still on its way into it
        val uncredited = open.filter { it.believed == null && (it.after == null || it.after !in windows) }
        if (uncredited.isNotEmpty()) {
            unit.atomically {
                for (batch in uncredited) {
                    batch.believed = batch.releases.mapIndexed { i, (val holder, val contents) ->
                        contents ?: ledger.totalsAt(holder).mapValues { it.value.raw }
                            .also { blockDrops.credit(batch.tokens[i], it) }
                    }
                }
            }
        }

        val now = GameClock.now()
        val closed = mutableListOf<Batch>()
        for (batch in open) {
            if (batch.closesAt > now) break
            if (batch.believed == null) continue
            val waiting = batch.tokens.any { it in outstanding }
            if (waiting && now < batch.closesAt + CLAIM_CEILING_TICKS) continue
            closed += batch
        }
        if (closed.isEmpty()) return
        open.removeAll(closed.toSet())

        val finished =
            closed.map { batch -> batch to batch.sorted(batch.tokens.map(blockDrops::finish)) }

        val tokens = closed.flatMapTo(TreeSet()) { it.tokens.asIterable() }
        try {
            unit.atomically {
                book(finished)
                // What waited on these windows goes right after them, in the same commit
                while (true) {
                    val works = followUpsOf(tokens).ifEmpty { break }
                    for (work in works) attempting("Move off a claimed drop found nothing to move", work)
                }
            }
        } finally {
            synchronized(followUps) { forget(tokens) }
        }

        for ([batch, _] in finished) batch.releases.forEach { differ.forget(it.holder) }
    }

    // A drop may be claimed before it is known what the chest had, and then sits with the block of the chest
    private fun Batch.sorted(results: List<BlockDrop.ReleaseResult>): List<BlockDrop.ReleaseResult> {
        val left = believed.orEmpty().map { it.toMutableMap() }
        val claimed = results.map { mutableListOf<BlockDrop.ClaimedDrop>() }
        for ([i, result] in results.withIndex()) {
            for (drop in result.claimed) {
                val had = { it: Int -> (left[it][drop.itemKey] ?: 0L) >= drop.quantity }
                val owner = if (had(i)) i else releases.indices.find { releases[it].at == releases[i].at && had(it) } ?: i
                left[owner].merge(drop.itemKey, -drop.quantity, Long::plus)
                claimed[owner] += drop
            }
        }
        return results.zip(claimed) { result, drops -> result.copy(claimed = drops) }
    }

    private fun lastAwaited(holders: Collection<HolderId>): Long? = holders.mapNotNull(waitingOn::get).maxOrNull()

    // The last look finds nothing and lets everyone go in one step: nothing slips in between
    private fun followUpsOf(tokens: Set<Long>): List<suspend () -> Unit> = synchronized(followUps) {
        tokens.flatMap { followUps.remove(it).orEmpty() }.also { if (it.isEmpty()) forget(tokens) }
    }

    private fun forget(tokens: Set<Long>) {
        waitingOn.values.removeAll(tokens)
        windows.removeAll(tokens)
        for (token in tokens) {
            outstanding.clear(token)
            followUps.remove(token)
        }
    }

    private suspend fun book(finished: List<Pair<Batch, List<BlockDrop.ReleaseResult>>>) {
        val work = finished.map { [batch, results] ->
            val flows = batch.releases.flatMapIndexed { i, (val holder, val contents1 = contents) ->
                val contents = contents1 ?: return@flatMapIndexed flowsFor(
                    holder,
                    batch.believed?.getOrNull(i).orEmpty(),
                    results[i]
                )
                recorder.topUp(batch.deed.unseen(), holder, contents)
                flowsFor(holder, contents, results[i])
            }
            batch to flows
        }
        for ([batch, flows] in work) {
            val [mints, rest] = flows.partition { (val destination, val kind) -> kind == FlowKind.MINT && destination !is HolderId.Entity }
            attempting("Block release touched untracked material") {
                recorder.book(batch.deed.unseen(), mints)
                recorder.book(batch.deed, rest)
            }
        }
    }

    private suspend fun attempting(failed: String, work: suspend () -> Unit) {
        val mark = unit.mark()
        try {
            work()
            unit.release(mark)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: IllegalStateException) {
            unit.rollbackTo(mark)
            logger.failed(failed, e, Then.NOT_RECORDED, Level.FINE)
        }
    }

    companion {
        private const val CLAIM_WINDOW_TICKS = 10L
        private const val CLAIM_CEILING_TICKS = 100L
        private const val TICK_MILLIS = 200L
        private const val FLUSH_POLL_MILLIS = 20L
        private const val FLUSH_TIMEOUT_MILLIS = 1_000L
    }
}
