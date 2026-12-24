package com.tracel.engine.rollback.material.wear

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.rollback.UndoStep
import com.tracel.engine.model.rollback.WearEnd
import com.tracel.engine.model.rollback.destinationFor
import com.tracel.engine.rollback.ledger.plan.asRun

/**
 * Tools whose damage has to go back: [ends] in their new hands, [leaving] for good.
 */
internal class WornTools(val ends: List<WearEnd>, val leaving: List<LotId>)

/**
 * Every tool [plan] reached, and who has it now.
 */
internal suspend fun LotLedger.toolsOf(plan: RollbackPlan, target: RollbackTarget, job: RollbackJobId): WornTools {
    val ends = LinkedHashMap<LotId, WearEnd>()
    val leaving = ArrayList<LotId>()

    for (step in plan.steps) when (step) {
        is RollbackStep.Take, is RollbackStep.TakeRun -> {
            val run = step.asRun() ?: continue
            for (k in 0 until run.size) {
                val lot = run.lotAt(k)
                ends[lot] = WearEnd(
                    history = lot,
                    lot = lot,
                    holder = target.destinationFor(plan, lot),
                    fresh = ends[lot]?.fresh == true,
                )
            }
        }

        is RollbackStep.Mint, is RollbackStep.Debt -> {
            val minted = findCompensateEdge(step.lotId, job)?.child ?: continue
            ends[minted] = WearEnd(
                history = step.lotId,
                lot = minted,
                holder = target.destinationFor(plan, step.lotId),
                fresh = true,
            )
        }

        is RollbackStep.Unmake -> {
            for ((lotId) in step.inputs) ends[lotId] = freshAt(lotId, step.holder)
            step.outputs.mapTo(leaving) { it.lotId }
        }
    }
    return WornTools(ends.values.toList(), leaving)
}

/**
 * The same for an undo.
 */
internal fun toolsOf(steps: List<UndoStep>): WornTools {
    val ends = ArrayList<WearEnd>()
    val leaving = ArrayList<LotId>()
    for (step in steps) when (step) {
        is UndoStep.Return -> ends += freshAt(step.lotId, step.to).copy(fresh = false)
        is UndoStep.Remake -> {
            for ([lotId, _, holder] in step.outputs) ends += freshAt(lotId, holder)
            for ((lotId) in step.inputs) leaving += lotId
        }

        is UndoStep.Retract -> Unit
    }
    return WornTools(ends, leaving)
}

private fun freshAt(lot: LotId, holder: HolderId): WearEnd = WearEnd(
    history = lot,
    lot = lot,
    holder = holder,
    fresh = true,
)
