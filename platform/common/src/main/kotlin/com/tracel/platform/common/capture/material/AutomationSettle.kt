package com.tracel.platform.common.capture.material

import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.server.Ticks

/**
 * What hoppers and droppers did, read a tick after the fact and booked together for one region.
 */
public class AutomationSettle internal constructor(
    private val ticks: Ticks,
    private val differ: SnapshotDiffer,
    private val recorder: Recorder,
    private val pending: PendingCaptures,
    private val capture: MaterialCapture,
    private val commits: CommitQueue,
) {
    private val settleBatches = ThreadLocal.withInitial { ArrayList<SettleBatch>() }

    private class SettleBatch(val anchor: BlockPos, val stocks: HashMap<HolderId, Stock>) {
        var closed = false
    }

    /**
     * Books what automation really did to [stocks], read a tick later and diffed together.
     *
     * `Paper` fires the move event before it knows whether the item fits: a sorter's filter hopper or a
     * dropper facing a full chest fires it every attempt and moves nothing. Diffing after the fact books
     * only what moved, and a chain that moved in one tick pairs up as moves, not burns and mints.
     */
    public fun settleLater(at: BlockPos, cause: CauseKind, vararg stocks: Stock) {
        val touched = stocks.associateBy { it.holder }
        val open = settleBatches.get()
        open.removeIf { synchronized(it) { it.closed } }
        for (candidate in open) {
            (val world, val x, val z) = candidate.anchor
            if (!ticks.owns(world, x shr 4, z shr 4)) continue
            synchronized(candidate) {
                if (!candidate.closed) {
                    candidate.stocks.putAll(touched)
                    return
                }
            }
        }
        val batch = SettleBatch(at, HashMap(touched))
        open += batch
        val scheduled = runCatching {
            pending.later(at) {
                val all = synchronized(batch) {
                    batch.closed = true
                    HashMap(batch.stocks)
                }
                settle(all, cause)
            }
        }.isSuccess
        if (!scheduled) open.remove(batch)
    }

    private fun settle(batch: Map<HolderId, Stock>, cause: CauseKind) {
        val totals = batch.mapValues { [_, stock] -> stock.totals() }
        val deed = Deed(cause)
        if (totals.keys.all { differ.seeded(it) }) {
            val deltas = totals.entries.flatMap { [holder, now] -> differ.diffIfSeeded(holder, now).orEmpty() }
            capture.change(deed, deltas)
            return
        }
        commits.committing(deed) {
            recorder.record(deed, totals.entries.flatMap { [holder, now] -> differ.diff(holder, now) })
        }
    }
}
