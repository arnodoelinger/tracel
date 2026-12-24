package com.tracel.engine.rollback.ledger.undo

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.rollback.RemakeInput
import com.tracel.engine.model.rollback.RemakeOutput
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.model.rollback.UndoStep
import com.tracel.engine.model.rollback.destinationFor

/**
 * Builds the [UndoStep]s that reverse an applied job, in the opposite order it was applied:
 * a craft was unmade before the steps that needed its ingredients, so it is made again after they are undone.
 *
 * Only what is still where the rollback put it is reversed. A destination emptied since (drained by a machine,
 * a drop that vanished, an entity gone) is no reason to abort the whole undo: it takes what is there.
 */
@RunsOn(ThreadContext.ASYNC)
public class UndoSteps(private val ledger: LotRepository) {
    public suspend fun plan(job: RollbackJobRecord): List<UndoStep> = ledger.reading {
        val balances = Balances(ledger)
        val steps = job.plan.steps.flatMap { if (it is RollbackStep.TakeRun) it.takes() else listOf(it) }
        steps.asReversed().mapNotNull { step ->
            when (step) {
                is RollbackStep.TakeRun -> error("Runs were expanded above.")
                is RollbackStep.Take -> giveBack(balances, step, job.deliveredTo(step))
                is RollbackStep.Mint, is RollbackStep.Debt -> retract(balances, job, step)
                is RollbackStep.Unmake -> remake(balances, step)
            }
        }
    }

    private fun RollbackJobRecord.deliveredTo(step: RollbackStep.OfLot): HolderId =
        target.destinationFor(plan, step.lotId)

    private suspend fun giveBack(balances: Balances, step: RollbackStep.Take, from: HolderId): UndoStep? {
        val itemKey = ledger.lot(step.lotId).itemKey
        val paid = balances.take(from, itemKey, step.quantity, step.lotId) ?: return null
        balances.add(step.holder, itemKey, paid.raw)
        return UndoStep.Return(
            itemKey = itemKey,
            quantity = paid,
            from = from,
            to = step.holder,
            lotId = step.lotId,
        )
    }

    private suspend fun retract(balances: Balances, job: RollbackJobRecord, step: RollbackStep.OfLot): UndoStep? {
        val itemKey = ledger.lot(step.lotId).itemKey
        val from = job.deliveredTo(step)
        val minted = ledger.findCompensateEdge(step.lotId, job.id)?.child
        val paid = balances.take(from, itemKey, step.quantity, minted) ?: return null
        return UndoStep.Retract(
            itemKey = itemKey,
            quantity = paid,
            from = from,
            originalLot = step.lotId,
            compensationLot = minted,
        )
    }

    private suspend fun remake(balances: Balances, step: RollbackStep.Unmake): UndoStep? {
        val inputs = step.inputs.map { [lotId, quantity] -> RemakeInput(lotId, ledger.lot(lotId).itemKey, quantity) }
        val needed = LinkedHashMap<ItemKey, Long>()
        for ((val itemKey, val quantity) in inputs) needed.merge(itemKey, quantity.raw, Long::plus)
        if (needed.any { [itemKey, count] -> balances.balanceOf(step.holder, itemKey) < count }) return null

        val outputs = step.outputs.map { [lotId, holder] -> RemakeOutput(lotId, ledger.lot(lotId).quantity, holder) }
        val product = Product(
            holder = step.holder,
            itemKey = ledger.lot(outputs.first().lotId).itemKey,
            quantity = Quantity(outputs.sumOf { it.quantity.raw }),
        )
        for ([itemKey, count] in needed) balances.add(step.holder, itemKey, -count)
        balances.add(product.holder, product.itemKey, product.quantity.raw)
        return UndoStep.Remake(outputs, product, inputs)
    }
}
