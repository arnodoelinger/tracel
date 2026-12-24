package com.tracel.engine.rollback.ledger.plan

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackStep

/**
 * A step that takes lots as a run of them, a single take being a run of one.
 * `null` for any other step.
 */
internal fun RollbackStep.asRun(): RollbackStep.TakeRun? = when (this) {
    is RollbackStep.TakeRun -> this
    is RollbackStep.Take -> RollbackStep.TakeRun(longArrayOf(lotId.raw), longArrayOf(quantity.raw), holder)
    is RollbackStep.Mint, is RollbackStep.Debt, is RollbackStep.Unmake -> null
}

/**
 * How much of a run goes where. All of a run is one item.
 */
internal inline fun RollbackStep.TakeRun.perDestination(destinationOf: (LotId) -> HolderId): Map<HolderId, Long> {
    val counts = LinkedHashMap<HolderId, Long>()
    for (k in 0 until size) counts.merge(destinationOf(lotAt(k)), quantities[k], Long::plus)
    return counts
}
