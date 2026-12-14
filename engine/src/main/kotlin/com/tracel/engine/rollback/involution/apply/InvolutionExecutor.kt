package com.tracel.engine.rollback.involution.apply

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.PendingBalances
import com.tracel.engine.ledger.burnBack
import com.tracel.engine.ledger.moveBack
import com.tracel.engine.ledger.recraft
import com.tracel.engine.ledger.uncompensate
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.rollback.involution.plan.InvolutionStep
import com.tracel.engine.rollback.journal.JournalExecutor
import com.tracel.engine.rollback.lease.Lease
import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.holder.SourceKind
import com.tracel.model.item.ItemKey
import com.tracel.model.log.Seq
import com.tracel.model.lot.LotPortion
import com.tracel.model.transaction.Transaction
import com.tracel.model.transaction.TxnId
import com.tracel.platform.storage.UnitOfWork

/**
 * Physically applies one [InvolutionStep] against the ledger.
 *
 * Takes a [Lease] for the same reason [JournalExecutor] does:
 * undoing a job touches exactly the lots the original rollback touched, and nothing else may
 * be mutating them concurrently while that happens.
 */
public class InvolutionExecutor(
    private val ledger: LotLedger,
    private val log: TransactionLog,
    private val nextSeq: suspend () -> Seq,
) : UnitOfWork by ledger {
    /**
     * Checks whether all steps can be applied without overdrawing any holder.
     *
     * Steps are checked in order, so a later step can spend items returned by an earlier one.
     *
     * The check is done before applying anything. Otherwise, a failed step could leave the undo only
     * partially applied. We don't want that.
     *
     * [InvolutionStep.Remake] spends its ingredients where [LotLedger.recraft] takes them:
     * at the product's holder.
     */
    public suspend fun checkSatisfiable(steps: List<InvolutionStep>): Unit = atomically {
        val books = PendingBalances(ledger)

        /**
         * Debit [amount] of [itemKey] from [holder].
         */
        suspend fun debit(holder: HolderId, itemKey: ItemKey, amount: Long) {
            val available = books.balanceOf(holder, itemKey)
            check(available >= amount) {
                "Insufficient balance at $holder for $itemKey: needed $amount, have $available."
            }
            books.add(holder, itemKey, -amount)
        }

        for (step in steps) {
            when (step) {
                is InvolutionStep.Return -> {
                    debit(step.from, step.itemKey, step.quantity.raw)
                    books.add(step.to, step.itemKey, step.quantity.raw)
                }

                is InvolutionStep.Retract -> debit(step.from, step.itemKey, step.quantity.raw)
                is InvolutionStep.Remake -> {
                    for ([_, itemKey, quantity] in step.inputs) debit(step.product.holder, itemKey, quantity.raw)
                    for ([_, quantity, holder] in step.outputs) books.add(holder, step.product.itemKey, quantity.raw)
                }
            }
        }
    }

    /**
     * Apply an [InvolutionStep] to the ledger.
     */
    public suspend fun apply(lease: Lease, step: InvolutionStep, txn: TxnId): Unit = atomically {
        val flows = when (step) {
            is InvolutionStep.Return -> {
                ledger.moveBack(step.from, step.to, step.lotId, step.itemKey, step.quantity, txn)
                listOf(Flow(step.itemKey, step.quantity, step.from, step.to, FlowKind.MOVE))
            }

            is InvolutionStep.Retract -> {
                // The mint's own lot
                val minted = checkNotNull(step.compensationLot) {
                    "The lot job ${lease.job} minted for ${step.originalLot} is gone; burning by FIFO would be a guess."
                }
                ledger.burnBack(step.from, minted, step.itemKey, step.quantity, SinkKind.ROLLBACK_BURN, txn)
                step.originalLot?.let { ledger.uncompensate(it, lease.job) }
                listOf(
                    Flow(
                        itemKey = step.itemKey,
                        quantity = step.quantity,
                        source = step.from,
                        destination = HolderId.Sink(SinkKind.ROLLBACK_BURN),
                        kind = FlowKind.BURN
                    )
                )
            }

            is InvolutionStep.Remake -> {
                val holder = step.product.holder
                ledger.recraft(
                    holder = holder,
                    outputs = step.outputs.map { (val lotId, val quantity, val holder1 = holder) ->
                        holder1 to LotPortion(
                            lotId,
                            quantity
                        ) },
                    inputs = step.inputs.map { (val lotId, val quantity) -> lotId to quantity },
                    txn = txn,
                )

                step.inputs.map { (val itemKey, val quantity) ->
                    Flow(
                        itemKey = itemKey,
                        quantity = quantity,
                        source = holder,
                        destination = HolderId.Sink(SinkKind.CRAFT_CONSUME),
                        kind = FlowKind.TRANSFORM_IN
                    )
                } + Flow(
                    itemKey = step.product.itemKey,
                    quantity = step.product.quantity,
                    source = HolderId.Source(SourceKind.CRAFT),
                    destination = holder,
                    kind = FlowKind.TRANSFORM_OUT
                )
            }
        }

        log.append(
            Transaction(
                id = txn,
                seq = nextSeq(),
                epochMillis = System.currentTimeMillis(),
                cause = CauseKind.INVOLUTION,
                causedBy = null,
                flows = flows
            )
        )
    }
}
