package com.tracel.engine.rollback.apply

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.compensate
import com.tracel.engine.ledger.compensationOf
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.rollback.plan.RollbackPlan
import com.tracel.engine.rollback.plan.RollbackTarget
import com.tracel.engine.rollback.plan.destinationFor
import com.tracel.engine.rollback.plan.step.RollbackStep
import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.holder.SourceKind
import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity
import com.tracel.model.log.Seq
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.transaction.Transaction
import com.tracel.model.transaction.TxnId
import com.tracel.platform.storage.UnitOfWork

/**
 * Physically applies one [RollbackStep] against the ledger.
 */
public class RollbackExecutor(
    private val ledger: LotLedger,
    private val log: TransactionLog,
    private val nextSeq: suspend () -> Seq,
) : UnitOfWork by ledger {
    private class Routing(val plan: RollbackPlan, val target: RollbackTarget)

    private data class Route(val from: HolderId, val to: HolderId)

    /**
     * Reads every lot [steps] name ahead, outside any unit: inside one, the whole storage
     * lock waited on those reads and the drainer with it.
     */
    public suspend fun prefetch(steps: List<RollbackStep>): Unit = ledger.prefetchLots(lotsNamedBy(steps))

    /**
     * Applies every one of [steps] and logs them as one transaction.
     */
    public suspend fun applyAll(
        job: RollbackJobId,
        steps: List<RollbackStep>,
        txn: TxnId,
        flowLimit: Int = MAX_FLOWS_PER_TRANSACTION,
        nextTxn: suspend () -> TxnId = { txn },
        plan: RollbackPlan? = null,
        target: RollbackTarget? = null,
    ): Unit = atomically {
        ledger.prefetchLots(lotsNamedBy(steps))

        val flows = ArrayList<Flow>(steps.size)
        val routing = if (plan != null && target != null) Routing(plan, target) else null

        var i = 0
        while (i < steps.size) {
            val step = steps[i]
            val dest = routing?.let { destinationOf(it.plan, it.target, step) }
            val batchable = (step is RollbackStep.Take && dest != null) ||
                    (step is RollbackStep.TakeRun && routing != null)
            if (routing != null && batchable) {
                i = takeBatch(steps, i, routing, flows)
            } else {
                flows += applyOne(job, step, txn, dest)
                i++
            }
        }

        logInChunks(flows, txn, flowLimit, nextTxn)
    }

    /**
     * Applies a rollback step to the world, and logs it.
     */
    public suspend fun apply(job: RollbackJobId, step: RollbackStep, txn: TxnId): Unit = atomically {
        val flows = applyOne(job, step, txn, dest = null)
        log.append(Transaction(txn, nextSeq(), System.currentTimeMillis(), CauseKind.ROLLBACK, causedBy = null, flows))
    }

    /**
     * Moves everything the job collected in escrow to where it belongs. It's the barrier between
     * taking and restoring.
     */
    public suspend fun release(job: RollbackJobId, plan: RollbackPlan, target: RollbackTarget, txn: TxnId): Unit =
        atomically {
            val escrow = HolderId.Escrow(job)
            val moved = LinkedHashMap<Pair<HolderId, ItemKey>, Long>()

            for (step in plan.steps) {
                if (step is RollbackStep.TakeRun) {
                    val itemKey = ledger.itemKeyOf(step.lotAt(0))
                    val byDestination = LinkedHashMap<HolderId, ArrayList<LotId>>()
                    for (k in 0 until step.size) {
                        val lot = step.lotAt(k)
                        if (ledger.currentHolderOf(lot) != escrow) continue
                        byDestination.getOrPut(target.destinationFor(plan, lot)) { ArrayList() } += lot
                    }
                    for ([destination, lots] in byDestination) {
                        val sent = ledger.moveExactAll(escrow, destination, lots).values.sumOf { it.raw }
                        moved.merge(destination to itemKey, sent, Long::plus)
                    }
                    continue
                }
                val traced = when (step) {
                    is RollbackStep.TakeRun -> continue
                    is RollbackStep.Take -> step.lotId
                    is RollbackStep.Mint -> step.lotId
                    is RollbackStep.Debt -> step.lotId
                    is RollbackStep.Unmake -> continue
                }
                val held = if (step is RollbackStep.Take) traced else ledger.compensationOf(traced, job) ?: continue

                // Directly delivered steps never went through escrow
                if (ledger.currentHolderOf(held) != escrow) continue
                val destination = target.destinationFor(plan, traced)
                ledger.moveExact(escrow, destination, held)
                moved.merge(destination to ledger.itemKeyOf(held), ledger.quantityOf(held).raw, Long::plus)
            }

            if (moved.isNotEmpty()) {
                val flows =
                    moved.map { [to, quantity] -> Flow(to.second, Quantity(quantity), escrow, to.first, FlowKind.MOVE) }
                log.append(
                    Transaction(
                        txn,
                        nextSeq(),
                        System.currentTimeMillis(),
                        CauseKind.ROLLBACK,
                        causedBy = null,
                        flows
                    )
                )
            }
        }

    private suspend fun takeBatch(
        steps: List<RollbackStep>,
        start: Int,
        routing: Routing,
        flows: MutableList<Flow>,
    ): Int {
        val routes = LinkedHashMap<Route, ArrayList<LotId>>()
        var end = start
        while (end < steps.size && addRoutes(steps[end], routing, routes)) end++

        val moved = HashMap<LotId, Quantity>()
        for ([route, lots] in routes) moved += ledger.moveExactAll(route.from, route.to, lots)

        for (index in start until end) {
            when (val done = steps[index]) {
                is RollbackStep.Take -> flows += takenFlow(done, routing, moved)
                is RollbackStep.TakeRun -> flows += takenRunFlows(done, routing, moved)
                else -> error("A batch of takes held a ${done::class.simpleName}.")
            }
        }
        return end
    }

    private fun addRoutes(
        step: RollbackStep,
        routing: Routing,
        routes: MutableMap<Route, ArrayList<LotId>>,
    ): Boolean {
        when (step) {
            is RollbackStep.Take -> {
                val to = destinationOf(routing.plan, routing.target, step) ?: return false
                routes.getOrPut(Route(step.holder, to)) { ArrayList() } += step.lotId
            }

            is RollbackStep.TakeRun -> for (k in 0 until step.size) {
                val lot = step.lotAt(k)
                val to = routing.target.destinationFor(routing.plan, lot)
                routes.getOrPut(Route(step.holder, to)) { ArrayList(step.size) } += lot
            }

            else -> return false
        }
        return true
    }

    private suspend fun takenFlow(done: RollbackStep.Take, routing: Routing, moved: Map<LotId, Quantity>): Flow {
        val quantity = moved.getValue(done.lotId)
        expectHeld(done.lotId, quantity.raw, done.holder, done.quantity.raw)
        val to = destinationOf(routing.plan, routing.target, done)
            ?: error("Lot ${done.lotId} lost its destination mid-batch.")
        return Flow(ledger.itemKeyOf(done.lotId), quantity, done.holder, to, FlowKind.MOVE)
    }

    private suspend fun takenRunFlows(
        done: RollbackStep.TakeRun,
        routing: Routing,
        moved: Map<LotId, Quantity>,
    ): List<Flow> {
        val itemKey = ledger.itemKeyOf(done.lotAt(0))
        val sent = LinkedHashMap<HolderId, Long>()
        for (k in 0 until done.size) {
            val lot = done.lotAt(k)
            val quantity = moved.getValue(lot).raw
            expectHeld(lot, quantity, done.holder, done.quantities[k])
            sent.merge(routing.target.destinationFor(routing.plan, lot), quantity, Long::plus)
        }
        return sent.map { [to, quantity] -> Flow(itemKey, Quantity(quantity), done.holder, to, FlowKind.MOVE) }
    }

    private suspend fun logInChunks(flows: List<Flow>, txn: TxnId, limit: Int, nextTxn: suspend () -> TxnId) {
        var from = 0
        var id = txn
        while (from < flows.size) {
            val until = minOf(from + limit, flows.size)
            log.append(
                Transaction(
                    id,
                    nextSeq(),
                    System.currentTimeMillis(),
                    CauseKind.ROLLBACK,
                    causedBy = null,
                    flows.subList(from, until)
                )
            )
            from = until
            if (from < flows.size) id = nextTxn()
        }
    }

    private fun lotsNamedBy(steps: List<RollbackStep>): Set<LotId> {
        val ids = HashSet<LotId>(steps.size)
        for (step in steps) {
            when (step) {
                is RollbackStep.Take -> ids += step.lotId
                is RollbackStep.TakeRun -> ids += step.lotAt(0)
                is RollbackStep.Mint -> ids += step.lotId
                is RollbackStep.Debt -> ids += step.lotId
                is RollbackStep.Unmake -> {
                    for ((lotId) in step.outputs) ids += lotId
                    for ((lotId) in step.inputs) ids += lotId
                }
            }
        }
        return ids
    }

    private suspend fun applyOne(job: RollbackJobId, step: RollbackStep, txn: TxnId, dest: HolderId?): List<Flow> {
        val escrow = dest ?: HolderId.Escrow(job)
        return when (step) {
            is RollbackStep.Take -> {
                val itemKey = ledger.itemKeyOf(step.lotId)
                val moved = if (dest != null) {
                    ledger.moveExact(step.holder, dest, step.lotId)
                } else {
                    ledger.withdrawExact(step.holder, step.lotId).also { ledger.deposit(escrow, listOf(it)) }.quantity
                }
                expectHeld(step.lotId, moved.raw, step.holder, step.quantity.raw)
                listOf(Flow(itemKey, moved, step.holder, escrow, FlowKind.MOVE))
            }

            // Only ever reached without a plan to route it: into escrow, whole, for release to deliver
            is RollbackStep.TakeRun -> {
                val moved = ledger.moveExactAll(step.holder, escrow, List(step.size) { step.lotAt(it) })
                var total = 0L
                for (k in 0 until step.size) {
                    val quantity = moved.getValue(step.lotAt(k)).raw
                    expectHeld(step.lotAt(k), quantity, step.holder, step.quantities[k])
                    total += quantity
                }
                listOf(Flow(ledger.itemKeyOf(step.lotAt(0)), Quantity(total), step.holder, escrow, FlowKind.MOVE))
            }

            is RollbackStep.Mint -> {
                val itemKey = ledger.itemKeyOf(step.lotId)
                ledger.compensate(escrow, step.lotId, step.quantity, txn, job)
                listOf(Flow(itemKey, step.quantity, HolderId.Source(SourceKind.ROLLBACK_MINT), escrow, FlowKind.MINT))
            }

            is RollbackStep.Debt -> {
                val itemKey = ledger.itemKeyOf(step.lotId)
                ledger.compensate(escrow, step.lotId, step.quantity, txn, job)
                listOf(Flow(itemKey, step.quantity, HolderId.Source(SourceKind.ROLLBACK_MINT), escrow, FlowKind.MINT))
            }

            is RollbackStep.Unmake -> {
                val outputKey = ledger.itemKeyOf(step.outputs.first().lotId)
                var outputQty = 0L

                // Throws for an output that moved since planning, before any ingredient comes back
                for ((lotId, holder) in step.outputs) outputQty += ledger.withdrawExact(holder, lotId).quantity.raw
                for ((lotId, quantity) in step.inputs) ledger.restore(step.holder, lotId, quantity)

                listOf(
                    Flow(
                        outputKey,
                        Quantity(outputQty),
                        step.holder,
                        HolderId.Sink(SinkKind.CRAFT_CONSUME),
                        FlowKind.TRANSFORM_IN
                    )
                ) +
                        step.inputs.map { (val lotId, val quantity) ->
                            Flow(
                                ledger.itemKeyOf(lotId),
                                quantity,
                                HolderId.Source(SourceKind.CRAFT),
                                step.holder,
                                FlowKind.TRANSFORM_OUT
                            )
                        }
            }
        }
    }

    private fun destinationOf(plan: RollbackPlan, target: RollbackTarget, step: RollbackStep): HolderId? = when (step) {
        is RollbackStep.Take -> target.destinationFor(plan, step.lotId)
        is RollbackStep.TakeRun -> null
        is RollbackStep.Mint -> target.destinationFor(plan, step.lotId)
        is RollbackStep.Debt -> target.destinationFor(plan, step.lotId)
        is RollbackStep.Unmake -> null
    }

    companion {
        public const val MAX_FLOWS_PER_TRANSACTION: Int = 8192
    }
}

private fun expectHeld(lot: LotId, held: Long, holder: HolderId, expected: Long) {
    check(held == expected) { "Lot $lot holds $held at $holder, the plan expected $expected." }
}
