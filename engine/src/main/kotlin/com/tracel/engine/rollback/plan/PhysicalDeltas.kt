package com.tracel.engine.rollback.plan

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.rollback.addDelta
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.RollbackPlan
import com.tracel.model.rollback.RollbackStep
import com.tracel.model.rollback.RollbackTarget
import com.tracel.model.rollback.destinationFor

/**
 * What applying [plan] changes in every real holder.
 *
 * Material that comes back to the holder it is taken from nets to zero.
 */
public suspend fun physicalDeltas(
    plan: RollbackPlan,
    target: RollbackTarget,
    ledger: LotLedger,
): Map<HolderId, Map<ItemKey, Long>> = ledger.reading {
    val deltas = mutableMapOf<HolderId, MutableMap<ItemKey, Long>>()
    val delivered = mutableMapOf<HolderId, MutableMap<ItemKey, Long>>()

    for (step in plan.steps) {
        val run = step.asRun() ?: continue
        val itemKey = ledger.lot(run.lotAt(0)).itemKey
        for ([to, count] in run.perDestination { target.destinationFor(plan, it) }) {
            deltas.addDelta(run.holder, itemKey, -count)
            deltas.addDelta(to, itemKey, count)
            delivered.addDelta(to, itemKey, count)
        }
    }

    for (step in plan.steps) {
        when (step) {
            is RollbackStep.Take, is RollbackStep.TakeRun -> Unit
            is RollbackStep.Mint -> {
                val itemKey = ledger.lot(step.lotId).itemKey
                val to = target.destinationFor(plan, step.lotId)

                // Nobody saw it go: a stack of the same item delivered there is most likely the lost one
                val known = if (step.reason == SinkKind.UNATTRIBUTED) delivered[to]?.get(itemKey) ?: 0L else 0L
                val covered = minOf(known, step.quantity.raw)
                if (covered > 0L) delivered.addDelta(to, itemKey, -covered)
                if (step.quantity.raw > covered) deltas.addDelta(to, itemKey, step.quantity.raw - covered)
            }

            is RollbackStep.Debt -> {
                val to = target.destinationFor(plan, step.lotId)
                deltas.addDelta(to, ledger.lot(step.lotId).itemKey, step.quantity.raw)
            }

            is RollbackStep.Unmake -> {
                for ((lotId, holder) in step.outputs) {
                    (val itemKey, val quantity) = ledger.lot(lotId)
                    deltas.addDelta(holder, itemKey, -quantity.raw)
                }
                for ((lotId, quantity) in step.inputs) {
                    deltas.addDelta(step.holder, ledger.lot(lotId).itemKey, quantity.raw)
                }
            }
        }
    }
    deltas
}
