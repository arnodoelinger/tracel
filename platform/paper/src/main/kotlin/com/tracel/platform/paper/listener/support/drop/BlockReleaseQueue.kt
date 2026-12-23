package com.tracel.platform.paper.listener.support.drop

import com.tracel.annotations.Unstable
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.ledger.LotLedger
import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.world.BlockPos
import com.tracel.platform.common.failure.Then
import com.tracel.platform.common.failure.failed
import com.tracel.platform.common.storage.UnitOfWork
import com.tracel.platform.paper.listener.support.flow.flowsFor
import com.tracel.platform.paper.listener.support.flow.worldgenMintFlows
import com.tracel.platform.paper.util.concurrent.GameClock
import com.tracel.platform.paper.util.concurrent.RefCount
import com.tracel.platform.common.failure.messageOrName
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*

private val logger = Logger.getLogger("BlockReleaseQueue")

/**
 * Batches block empties so claim windows, ledger reads, and vanilla drops become one story.
 *
 * Region thread sees the break; storage has believed stock; vanilla drops a tick later. Open the
 * window first, then mint-then-move unseen material, move claimed drops, burn believed leftovers.
 *
 * Empty drops write nothing.
 */
@Unstable
class BlockReleaseQueue(
    private val unit: UnitOfWork,
    private val ledger: LotLedger,
    private val blockDrops: BlockDrop,
    private val differ: SnapshotDiffer,
    private val recorder: Recorder,
) {
    private val open = ConcurrentLinkedQueue<Batch>()
    private val waitingOn = ConcurrentHashMap<HolderId, Long>()
    private val followUps = ConcurrentHashMap<Long, ConcurrentLinkedQueue<FollowUp>>()
    private val outstanding = RefCount<Long>()

    private class Batch(
        val releases: List<BlockRelease>,
        val tokens: LongArray,
        val cause: CauseKind,
        val causedBy: HolderId?,
        val epochMillis: Long,
        val at: BlockPos?,
        val closesAt: Long,
    ) {
        var believed: List<Map<ItemKey, Long>>? = null
    }

    private class FollowUp(
        val flow: Flow,
        val cause: CauseKind,
        val causedBy: HolderId?,
        val epochMillis: Long,
        val at: BlockPos?
    )

    /**
     * [drop] spawned inside the window [token] belongs to; whatever happens to it waits for that window,
     * and the window waits for its claim ([claimed]) past its time, up to a ceiling: a region at 6 TPS
     * reached the claim after the window had burned the stock and the drop was minted unattributed.
     */
    fun hold(drop: HolderId, token: Long) {
        waitingOn[drop] = token
        outstanding.hold(token)
    }

    /**
     * The claim [hold] promised for [token] is in.
     */
    fun claimed(token: Long) {
        outstanding.release(token)
    }

    /**
     * Queues [flow] behind the window [flow]'s source drop is waiting for.
     *
     * A hopper under a farm or a player standing on the block picks the drop up in a tick or two; booked
     * at once that pickup found no lot and was rejected, and the item went off the books for good.
     *
     * @return `false` when the drop waits for nothing and the flow can go straight to the ledger.
     */
    fun afterRelease(
        flow: Flow,
        cause: CauseKind,
        causedBy: HolderId?,
        epochMillis: Long,
        at: BlockPos? = null
    ): Boolean {
        val token = waitingOn[flow.source] ?: return false
        followUps.computeIfAbsent(token) { ConcurrentLinkedQueue() } += FollowUp(flow, cause, causedBy, epochMillis, at)
        return true
    }

    /**
     * Region-thread open: the claim window must exist before the next tick's vanilla spawn.
     */
    fun open(
        releases: List<BlockRelease>,
        cause: CauseKind,
        causedBy: HolderId?,
        epochMillis: Long,
        at: BlockPos? = null,
    ) {
        if (releases.isEmpty()) return
        val tokens = LongArray(releases.size) { i ->
            (val world, val x, val y, val z) = releases[i]
            blockDrops.open(world, x, y, z)
        }
        open += Batch(
            releases,
            tokens,
            cause,
            causedBy,
            epochMillis,
            at,
            GameClock.now() + CLAIM_WINDOW_TICKS
        )
    }

    /**
     * Starts a coroutine, runs `pass()`.
     */
    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            delay(TICK_MILLIS.milliseconds)
            runCatching { pass() }.onFailure {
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
    suspend fun flush(timeoutMs: Long = FLUSH_TIMEOUT_MILLIS) {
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
    suspend fun pass() {
        val uncredited = open.filter { it.believed == null }
        if (uncredited.isNotEmpty()) {
            unit.atomically {
                for (batch in uncredited) {
                    batch.believed = batch.releases.mapIndexed { i, release ->
                        val believed =
                            release.contents ?: ledger.totalsAt(release.holder).mapValues { it.value.raw }
                        blockDrops.credit(batch.tokens[i], believed)
                        believed
                    }
                }
            }
        }

        val now = GameClock.now()
        val closed = mutableListOf<Batch>()
        for (batch in open) {
            if (batch.closesAt > now) break
            val waiting = batch.tokens.any { it in outstanding }
            if (waiting && now < batch.closesAt + CLAIM_CEILING_TICKS) continue
            closed += batch
        }
        if (closed.isEmpty()) return
        open.removeAll(closed.toSet())

        val finished =
            closed.map { batch -> batch to batch.releases.indices.map { i -> blockDrops.finish(batch.tokens[i]) } }

        // What waited on these windows goes right after them, in the same commit
        val tokens = closed.flatMapTo(HashSet()) { it.tokens.asIterable() }
        waitingOn.entries.removeIf { it.value in tokens }
        for (token in tokens) outstanding.clear(token)
        val after = tokens.flatMap { token -> followUps.remove(token).orEmpty() }

        unit.atomically {
            val work = finished.map { [batch, results] ->
                val flows = batch.releases.flatMapIndexed { i, release ->
                    val contents = release.contents ?: return@flatMapIndexed flowsFor(
                        release.holder,
                        batch.believed?.getOrNull(i).orEmpty(),
                        results[i]
                    )
                    val ledger = ledger.totalsAt(release.holder).mapValues { it.value.raw }
                    val unseen = contents.mapValues { [key, qty] -> qty - (ledger[key] ?: 0L) }.filterValues { it > 0L }
                    if (unseen.isNotEmpty()) recorder.recordDirect(
                        worldgenMintFlows(unseen, release.holder),
                        batch.epochMillis - 1,
                        CauseKind.NATURAL,
                        null,
                        batch.at
                    )
                    flowsFor(release.holder, contents, results[i])
                }
                batch to flows
            }
            for ([batch, flows] in work) {
                if (flows.isEmpty()) continue
                // Savepoint per batch: one unseen-material failure must not unwind the rest of the commit
                val mark = unit.mark()
                try {
                    val [mints, rest] = flows.partition { it.kind == FlowKind.MINT && it.destination !is HolderId.Entity }
                    if (mints.isNotEmpty()) recorder.recordDirect(
                        mints,
                        batch.epochMillis - 1,
                        CauseKind.NATURAL,
                        null,
                        batch.at
                    )
                    if (rest.isNotEmpty()) recorder.recordDirect(
                        rest,
                        batch.epochMillis,
                        batch.cause,
                        batch.causedBy,
                        batch.at
                    )
                    unit.release(mark)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: IllegalStateException) {
                    unit.rollbackTo(mark)
                    logger.failed(
                        "Block release touched untracked material",
                        e,
                        Then.NOT_RECORDED,
                        Level.FINE,
                    )
                }
            }
            for (follow in after) {
                val mark = unit.mark()
                try {
                    recorder.recordDirect(
                        listOf(follow.flow),
                        follow.epochMillis,
                        follow.cause,
                        follow.causedBy,
                        follow.at
                    )
                    unit.release(mark)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: IllegalStateException) {
                    unit.rollbackTo(mark)
                    logger.failed(
                        "Move off a claimed drop found nothing to move",
                        e,
                        Then.NOT_RECORDED,
                        Level.FINE,
                    )
                }
            }
        }

        for ([batch, _] in finished) batch.releases.forEach { differ.forget(it.holder) }
    }

    companion {
        private const val CLAIM_WINDOW_TICKS = 10L
        private const val CLAIM_CEILING_TICKS = 100L
        private const val TICK_MILLIS = 200L
        private const val FLUSH_POLL_MILLIS = 20L
        private const val FLUSH_TIMEOUT_MILLIS = 1_000L
    }
}
