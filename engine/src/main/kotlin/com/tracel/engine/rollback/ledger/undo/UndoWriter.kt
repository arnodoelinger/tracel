package com.tracel.engine.rollback.ledger.undo

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.*
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.LotMove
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
            val txns = List((steps.size + BATCH - 1) / BATCH) { nextTxnId() }
            val flows = apply(steps, job) { index -> txns[index / BATCH] }
            for ([batch, part] in flows.chunked(BATCH).withIndex()) jobLog.write(txns[batch], part.flatten())
            journal.markCompleted(job, 0, steps.size)
        }
    }

    private suspend fun apply(steps: List<UndoStep>, job: RollbackJobId, txnOf: (Int) -> TxnId): List<List<Flow>> {
        val flows = ArrayList<List<Flow>>(steps.size)
        var reach = MOVES
        while (flows.size < steps.size) {
            val moves = movesFrom(steps, flows.size, reach)
            val made = ledger.rehomeWhole(moves)
            for (_ in 0 until made) flows += listOf((steps[flows.size] as UndoStep.Return).flow())
            reach = minOf(MOVES, maxOf(1, made * 2))
            if (made < moves.size || moves.isEmpty()) {
                val at = flows.size
                flows += apply(steps[at], job, txnOf(at))
            }
        }
        return flows
    }

    private fun movesFrom(steps: List<UndoStep>, from: Int, limit: Int): List<LotMove> {
        val moves = ArrayList<LotMove>()
        for (at in from until minOf(from + limit, steps.size)) {
            (val quantity, val from1 = from, val to, val lotId) = steps[at] as? UndoStep.Return ?: break
            moves += LotMove(lotId, from1, to, quantity)
        }
        return moves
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
        return step.flow()
    }

    private fun UndoStep.Return.flow() = Flow(itemKey, quantity, from, to, FlowKind.MOVE)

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
        private const val MOVES = 65_536
    }
}
