package com.tracel.engine.rollback.ledger.undo

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.burnBack
import com.tracel.engine.ledger.craftFlows
import com.tracel.engine.ledger.moveBack
import com.tracel.engine.ledger.recraft
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.UndoStep
import com.tracel.engine.model.transaction.TxnId
import com.tracel.engine.rollback.ledger.LedgerJournal
import com.tracel.engine.rollback.ledger.LedgerLog

/**
 * Applies the steps of an undo to the ledger, all of them or none.
 */
@RunsOn(ThreadContext.STORAGE)
public class UndoWriter(
    private val ledger: LotLedger,
    log: TransactionLog,
    private val journal: LedgerJournal,
    private val nextTxnId: suspend () -> TxnId,
    nextSeq: suspend () -> Seq,
) {
    private val jobLog = LedgerLog(log, CauseKind.INVOLUTION, nextTxnId, nextSeq)

    /**
     * Applies [steps] in one unit. A holder that cannot pay fails it, and then nothing has moved.
     */
    public suspend fun execute(job: RollbackJobId, steps: List<UndoStep>) {
        if (steps.isEmpty()) return
        ledger.atomically {
            for (batch in steps.chunked(BATCH)) {
                val txn = nextTxnId()
                jobLog.write(txn, batch.flatMap { apply(it, job, txn) })
            }
            journal.markCompleted(job, 0, steps.size)
        }
    }

    private suspend fun apply(step: UndoStep, job: RollbackJobId, txn: TxnId): List<Flow> = when (step) {
        is UndoStep.Return -> listOf(giveBack(step, txn))
        is UndoStep.Retract -> listOf(burn(step, job, txn))
        is UndoStep.Remake -> remake(step, txn)
    }

    private suspend fun giveBack(step: UndoStep.Return, txn: TxnId): Flow {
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

    private suspend fun burn(step: UndoStep.Retract, job: RollbackJobId, txn: TxnId): Flow {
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

    private suspend fun remake(step: UndoStep.Remake, txn: TxnId): List<Flow> {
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
