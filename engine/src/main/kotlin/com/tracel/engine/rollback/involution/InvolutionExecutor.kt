package com.tracel.engine.rollback.involution

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.burnBack
import com.tracel.engine.ledger.craftFlows
import com.tracel.engine.ledger.moveBack
import com.tracel.engine.ledger.recraft
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.rollback.JobLog
import com.tracel.engine.rollback.journal.Journal
import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.log.Seq
import com.tracel.model.lot.LotPortion
import com.tracel.model.rollback.InvolutionStep
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.transaction.TxnId

/**
 * Applies the steps of an undo to the ledger, all of them or none.
 */
@RunsOn(ThreadContext.STORAGE)
public class InvolutionExecutor(
    private val ledger: LotLedger,
    log: TransactionLog,
    private val journal: Journal,
    private val nextTxnId: suspend () -> TxnId,
    nextSeq: suspend () -> Seq,
) {
    private val jobLog = JobLog(log, CauseKind.INVOLUTION, nextTxnId, nextSeq)

    /**
     * Applies [steps] in one unit. A holder that cannot pay fails it, and then nothing has moved.
     */
    public suspend fun execute(job: RollbackJobId, steps: List<InvolutionStep>) {
        if (steps.isEmpty()) return
        ledger.atomically {
            for (batch in steps.chunked(BATCH)) {
                val txn = nextTxnId()
                jobLog.write(txn, batch.flatMap { apply(it, job, txn) })
            }
            journal.markCompleted(job, 0, steps.size)
        }
    }

    private suspend fun apply(step: InvolutionStep, job: RollbackJobId, txn: TxnId): List<Flow> = when (step) {
        is InvolutionStep.Return -> listOf(giveBack(step, txn))
        is InvolutionStep.Retract -> listOf(burn(step, job, txn))
        is InvolutionStep.Remake -> remake(step, txn)
    }

    private suspend fun giveBack(step: InvolutionStep.Return, txn: TxnId): Flow {
        ledger.moveBack(
            from = step.from,
            to = step.to,
            lotId = step.lotId,
            itemKey = step.itemKey,
            quantity = step.quantity,
            txn = txn,
        )
        return Flow(step.itemKey, step.quantity, step.from, step.to, FlowKind.MOVE)
    }

    private suspend fun burn(step: InvolutionStep.Retract, job: RollbackJobId, txn: TxnId): Flow {
        val minted = checkNotNull(step.compensationLot) {
            "The lot job $job minted for ${step.originalLot} is gone; burning by FIFO would be a guess."
        }
        ledger.burnBack(
            from = step.from,
            lotId = minted,
            itemKey = step.itemKey,
            quantity = step.quantity,
            reason = SinkKind.ROLLBACK_BURN,
            txn = txn,
        )
        step.originalLot?.let { ledger.removeEdge(it, minted) }
        return Flow(step.itemKey, step.quantity, step.from, HolderId.Sink(SinkKind.ROLLBACK_BURN), FlowKind.BURN)
    }

    private suspend fun remake(step: InvolutionStep.Remake, txn: TxnId): List<Flow> {
        val holder = step.product.holder
        ledger.recraft(
            holder = holder,
            outputs = step.outputs.map { it.holder to LotPortion(it.lotId, it.quantity) },
            inputs = step.inputs.map { it.lotId to it.quantity },
            txn = txn,
        )
        return craftFlows(step.inputs.map { Ingredient(holder, it.itemKey, it.quantity) }, step.product)
    }

    companion {
        private const val BATCH = 4096
    }
}
