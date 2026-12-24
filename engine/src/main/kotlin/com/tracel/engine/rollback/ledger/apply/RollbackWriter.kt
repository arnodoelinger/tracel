package com.tracel.engine.rollback.ledger.apply

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.compensate
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.rollback.destinationFor
import com.tracel.engine.model.transaction.TxnId
import com.tracel.engine.rollback.ledger.LedgerJournal
import com.tracel.engine.rollback.ledger.LedgerLog
import com.tracel.engine.rollback.ledger.plan.asRun
import com.tracel.engine.rollback.ledger.plan.perDestination

/**
 * Applies a [RollbackPlan] to the ledger, all of it or nothing.
 */
@RunsOn(ThreadContext.STORAGE)
public class RollbackWriter(
    private val ledger: LotLedger,
    log: TransactionLog,
    private val journal: LedgerJournal,
    private val nextTxnId: suspend () -> TxnId,
    nextSeq: suspend () -> Seq,
) {
    private val jobLog = LedgerLog(log, CauseKind.ROLLBACK, nextTxnId, nextSeq)

    /**
     * Whether [plan] was applied for [job].
     */
    public suspend fun finished(job: RollbackJobId, plan: RollbackPlan): Boolean =
        plan.steps.isEmpty() || journal.isCompleted(job, plan.steps.size)

    /**
     * Applies [plan] in one unit: a capture landing in the middle would strand a half-applied job.
     * Does nothing if it was applied before.
     */
    public suspend fun execute(job: RollbackJobId, plan: RollbackPlan, target: RollbackTarget) {
        if (finished(job, plan)) return

        // The unit holds the storage lock start to end; what it only reads is read before it opens
        ledger.prefetchLots(lotsNamedBy(plan.steps))
        ledger.atomically {
            for (from in plan.steps.indices step BATCH) {
                val batch = plan.steps.subList(from, minOf(from + BATCH, plan.steps.size))
                applyBatch(job, batch) { lot -> target.destinationFor(plan, lot) }
            }
            journal.markCompleted(job, 0, plan.steps.size + 1)
        }
    }

    private suspend fun applyBatch(
        job: RollbackJobId,
        steps: List<RollbackStep>,
        destinationOf: (LotId) -> HolderId,
    ) {
        ledger.prefetchLots(lotsNamedBy(steps))
        val txn = nextTxnId()
        val flows = ArrayList<Flow>(steps.size)

        // Crafts first: a take may want an ingredient they give back
        for (step in steps) if (step is RollbackStep.Unmake) flows += unmake(step)
        flows += takeAll(steps.mapNotNull { it.asRun() }, destinationOf)
        for (step in steps) {
            if (step is RollbackStep.Mint || step is RollbackStep.Debt) {
                flows += mint(job, step, destinationOf(step.lotId), txn)
            }
        }
        jobLog.write(txn, flows)
    }

    private suspend fun unmake(step: RollbackStep.Unmake): List<Flow> {
        val destroyed = step.outputs.sumOf { [lotId, holder] -> ledger.takeLot(holder, lotId).quantity.raw }
        val undone = Flow(
            itemKey = ledger.lot(step.outputs.first().lotId).itemKey,
            quantity = Quantity(destroyed),
            source = step.holder,
            destination = HolderId.Sink(SinkKind.CRAFT_CONSUME),
            kind = FlowKind.TRANSFORM_IN,
        )
        return listOf(undone) + step.inputs.map { [lotId, quantity] ->
            val _ = ledger.place(step.holder, lotId, quantity)
            Flow(
                itemKey = ledger.lot(lotId).itemKey,
                quantity = quantity,
                source = HolderId.Source(SourceKind.CRAFT),
                destination = step.holder,
                kind = FlowKind.TRANSFORM_OUT,
            )
        }
    }

    private suspend fun takeAll(
        runs: List<RollbackStep.TakeRun>,
        destinationOf: (LotId) -> HolderId,
    ): List<Flow> {
        val routes = LinkedHashMap<Pair<HolderId, HolderId>, ArrayList<LotId>>()
        for (run in runs) {
            for (k in 0 until run.size) {
                val lot = run.lotAt(k)
                routes.getOrPut(run.holder to destinationOf(lot)) { ArrayList() } += lot
            }
        }

        val moved = HashMap<LotId, Quantity>()
        for ([route, lots] in routes) moved += ledger.rehomeAll(route.first, route.second, lots)

        return runs.flatMap { run ->
            for (k in 0 until run.size) {
                val lot = run.lotAt(k)
                val held = moved.getValue(lot).raw
                check(held == run.quantities[k]) {
                    "Lot $lot holds $held at ${run.holder}, the plan expected ${run.quantities[k]}."
                }
            }
            val itemKey = ledger.lot(run.lotAt(0)).itemKey
            run.perDestination(destinationOf).map { [to, count] ->
                Flow(itemKey, Quantity(count), run.holder, to, FlowKind.MOVE)
            }
        }
    }

    private suspend fun mint(job: RollbackJobId, step: RollbackStep.OfLot, to: HolderId, txn: TxnId): Flow {
        ledger.compensate(to, step.lotId, step.quantity, txn, job)
        return Flow(
            itemKey = ledger.lot(step.lotId).itemKey,
            quantity = step.quantity,
            source = HolderId.Source(SourceKind.ROLLBACK_MINT),
            destination = to,
            kind = FlowKind.MINT,
        )
    }

    private fun lotsNamedBy(steps: List<RollbackStep>): Set<LotId> {
        val ids = HashSet<LotId>(steps.size)
        for (step in steps) {
            when (step) {
                is RollbackStep.OfLot -> ids += step.lotId
                is RollbackStep.TakeRun -> ids += step.lotAt(0)
                is RollbackStep.Unmake -> {
                    step.outputs.mapTo(ids) { it.lotId }
                    step.inputs.mapTo(ids) { it.lotId }
                }
            }
        }
        return ids
    }

    companion {
        private const val BATCH = 4096
    }
}
