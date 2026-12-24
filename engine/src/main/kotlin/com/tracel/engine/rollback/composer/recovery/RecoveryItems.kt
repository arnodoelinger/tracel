package com.tracel.engine.rollback.composer.recovery

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.material.deltas.Deltas

/**
 * What the undo of a job hands back, worked out from the job alone: its ledger has moved,
 * so there are no undo steps left to ask.
 */
internal class RecoveryItems(
    private val material: Materials,
    private val ledger: LotLedger,
) {
    suspend fun of(job: RollbackJobRecord): Deltas {
        val anew = pilesAnew(job.plan)
        val back = HashMap<HolderId, Map<ItemKey, Long>>()
        for ([was, moved] in material.deltasFor(job.plan, job.target)) {
            back.merge(anew[was] ?: was, moved.mapValues { -it.value }) { one, other ->
                (one.keys + other.keys).associateWith { (one[it] ?: 0L) + (other[it] ?: 0L) }
            }
        }
        return back
    }

    // A pile that was gone lies there again as another entity, and the ledger knows it by that
    private suspend fun pilesAnew(plan: RollbackPlan): Map<HolderId, HolderId> {
        val anew = HashMap<HolderId, HolderId>()
        suspend fun look(was: HolderId, lot: LotId) {
            if (was !is HolderId.ItemEntity) return
            val now = ledger.currentHolderOf(lot)
            if (now is HolderId.ItemEntity && now != was) anew[was] = now
        }
        for (step in plan.steps) when (step) {
            is RollbackStep.Take -> look(step.holder, step.lotId)
            is RollbackStep.TakeRun -> look(step.holder, step.lotAt(0))
            is RollbackStep.Unmake -> for ((lotId, holder) in step.outputs) look(holder, lotId)
            is RollbackStep.Mint, is RollbackStep.Debt -> Unit
        }
        return anew
    }
}
