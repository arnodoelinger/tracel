package com.tracel.engine.rollback.material.deltas

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.rollback.UndoStep
import com.tracel.engine.model.rollback.destinationFor
import com.tracel.engine.rollback.ledger.plan.asRun
import com.tracel.engine.rollback.ledger.plan.perDestination
import com.tracel.engine.rollback.material.deltas.addDelta

/**
 * What applying [plan] changes in every real holder.
 *
 * Material that comes back to the holder it is taken from nets to zero.
 */
public suspend fun physicalDeltas(
    plan: RollbackPlan,
    target: RollbackTarget,
    ledger: LotLedger,
): Deltas = ledger.reading {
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

/**
 * Net physical change per real holder undoing [steps] implies.
 */
public fun physicalDeltasForUndo(
    steps: List<UndoStep>,
    noise: Set<LotId>? = null
): Deltas {
    val deltas = mutableMapOf<HolderId, MutableMap<ItemKey, Long>>()
    val returned = HashMap<Pair<HolderId, ItemKey>, Long>()

    /**
     * Add the given amount of the given item key to the given holder.
     */
    fun add(holder: HolderId, itemKey: ItemKey, amount: Long) = deltas.addDelta(holder, itemKey, amount)

    for (step in steps) if (step is UndoStep.Return) returned.merge(
        step.from to step.itemKey,
        step.quantity.raw,
        Long::plus
    )

    for (step in steps) {
        when (step) {
            is UndoStep.Return -> {
                add(step.from, step.itemKey, -step.quantity.raw)
                add(step.to, step.itemKey, step.quantity.raw)
            }
            is UndoStep.Retract -> {
                val account = step.from to step.itemKey
                val coverable = noise == null || step.originalLot in noise
                val covered = if (!coverable) 0L else minOf(returned[account] ?: 0L, step.quantity.raw)
                if (covered > 0L) returned[account] = returned.getValue(account) - covered
                if (step.quantity.raw > covered) add(step.from, step.itemKey, covered - step.quantity.raw)
            }
            is UndoStep.Remake -> {
                for ([_, itemKey, quantity] in step.inputs) add(step.product.holder, itemKey, -quantity.raw)
                // Back to the holders the unmake took the pieces off, which for a split output
                // need not be the one the ingredients came from.
                for ([_, quantity, holder] in step.outputs) add(holder, step.product.itemKey, quantity.raw)
            }
        }
    }
    return deltas
}
