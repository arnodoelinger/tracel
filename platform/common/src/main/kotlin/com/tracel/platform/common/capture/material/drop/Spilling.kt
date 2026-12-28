package com.tracel.platform.common.capture.material.drop

import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.Then
import com.tracel.engine.common.io.failed
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.material.Fallen
import com.tracel.platform.common.capture.material.flow.releaseFlows
import com.tracel.platform.common.scheduler.TracelSchedulers
import com.tracel.platform.common.server.Ticks
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.runtime.Warnings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.coroutines.resume

private val logger = Logger.getLogger("com.tracel.Spilling")

// Folia: wait out the blast tick or spawned UUIDs die and rollback compensates
private const val SETTLE_TICKS = 2L

/**
 * Contents `Tracel` lets fall itself, so that whoever picks them up takes them
 * from the right holder.
 */
public class Spilling(
    private val schedulers: TracelSchedulers,
    private val ticks: Ticks,
    private val unit: UnitOfWork,
    private val ledger: LotLedger,
    private val differ: SnapshotDiffer,
    private val recorder: Recorder,
    private val pending: PendingCaptures,
) {
    /**
     * [holder] is gone, and what was [removed] from it falls out [at] this point.
     * Whatever else a [shared] one has is still there.
     * [andThen] runs once it is booked.
     */
    internal fun release(
        deed: Deed,
        holder: HolderId,
        at: Place,
        removed: List<Fallen>,
        shared: Boolean,
        andThen: (suspend () -> Unit)?,
    ) {
        val placed = Deed(deed.cause, deed.by, at.block, deed.millis)
        // Flush / owed: two region ticks plus storage sit between return and write; untracked flush skips them
        pending.launch {
            try {
                val believed = unit.atomically { ledger.totalsAt(holder) }.mapValues { it.value.raw }
                // Physical truth hits the floor; ledger only sizes the mint vs move (releaseFlows)
                val release = HashMap<ItemKey, Long>()
                for (stack in removed) release.merge(stack.key, stack.count, Long::plus)
                if (release.isNotEmpty()) {
                    val spawned = withContext(schedulers.region(HolderId.Block(at.block))) {
                        settle(at)
                        removed.mapNotNull { stack -> stack.drop(at)?.let { HolderDelta(it, stack.key, stack.count) } }
                    }
                    if (spawned.isEmpty()) {
                        logger.warning("World of $holder unloaded before its contents could be respawned. The contents are lost.")
                    }
                    val [mints, rest] = releaseFlows(holder, believed, release, spawned)
                        .filterNot { shared && it.kind == FlowKind.BURN }
                        .partition { it.kind == FlowKind.MINT }
                    unit.atomically {
                        recorder.book(placed.unseen(), mints)
                        recorder.book(placed, rest)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: IllegalStateException) {
                logger.failed("Untracked material in $holder", e, Then.NOT_RECORDED, Level.FINE)
            }
            differ.forget(holder)
            andThen?.invoke()
        }
    }

    /**
     * Writes [deltas] on their own. [giver] had what it gave, whether the ledger knows or not,
     * or [made] it on the spot.
     */
    internal fun recordAt(deed: Deed, deltas: List<HolderDelta>, giver: HolderId?, made: Boolean) {
        if (deltas.isEmpty()) return
        // Owed before launch: click-then-rollback flush used to skip this write
        pending.launch {
            try {
                unit.atomically { record(deed, deltas, giver, made) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: IllegalStateException) {
                Warnings.once(logger, "untracked:${deed.cause}:${deed.by ?: deed.at}") {
                    "Material in $deed is not on the ledger's books (${e.message}). It was not recorded, " +
                            "and a rollback cannot put back what was never written down."
                }
            }
        }
    }

    internal suspend fun record(deed: Deed, deltas: List<HolderDelta>, giver: HolderId?, made: Boolean) {
        if (giver != null && !made) {
            val leaving = LinkedHashMap<ItemKey, Long>()
            for ([holder, item, delta] in deltas) {
                if (holder == giver && delta < 0L) leaving.merge(item, -delta, Long::plus)
            }
            val missing = recorder.topUp(deed.unseen(), giver, leaving)
            for ([item, amount] in missing) differ.adjust(giver, item, amount)
        }
        // Made and given in one transaction
        recorder.record(deed, deltas) { made && it == giver }
    }

    private suspend fun settle(at: Place) = suspendCancellableCoroutine { waiting ->
        val [world, x, _, z] = at.block
        val _ = ticks.later(world, x shr 4, z shr 4, SETTLE_TICKS) { if (waiting.isActive) waiting.resume(Unit) }
    }
}
