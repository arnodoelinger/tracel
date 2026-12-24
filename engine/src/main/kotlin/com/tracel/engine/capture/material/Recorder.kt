package com.tracel.engine.capture.material

import com.tracel.engine.capture.Deed
import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.craftFlows
import com.tracel.engine.ledger.used
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.FlowLot
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.transaction.TxnId

/**
 * Applies what moved to the ledger and logs it as one [Transaction].
 */
public class Recorder(
    private val ledger: LotLedger,
    private val log: TransactionLog,
    private val nextTxnId: suspend () -> TxnId,
    private val leftOut: LeftOut = LeftOut.nothing,
    private val nextSeq: suspend () -> Seq,
) {
    /**
     * Works out who gave to whom and books it.
     *
     * [mintable] is for callers stating physical truth they watched happen. It names
     * the holders whose ignorance is permanent.
     *
     * @return `null` when nothing moved.
     *
     * @see coverShortfall
     */
    public suspend fun record(
        deed: Deed,
        deltas: List<HolderDelta>,
        mintable: (HolderId) -> Boolean = { false },
    ): Transaction? = book(deed, deltas.toFlows(), mintable)

    /**
     * Books [flows] as they are, but for what is left out. All of them or none.
     */
    public suspend fun book(
        deed: Deed,
        flows: List<Flow>,
        mintable: (HolderId) -> Boolean = { false },
    ): Transaction? {
        val kept = if (deed.cause.isBookkeeping) flows else flows.mapNotNull(leftOut::trim)
        if (kept.isEmpty()) return null
        return ledger.atomically {
            // Mints go first: the withdrawal needs them, and the row then says where the material came from
            val all = ledger.coverShortfall(kept, mintable) + kept
            val txn = nextTxnId()
            val lots = all.flatMapIndexed { i, flow -> lotsOf(i, apply(flow, txn)) }
            append(txn, deed, all, lots)
        }
    }

    /**
     * Everything [from] had is now at [to].
     */
    public suspend fun empty(deed: Deed, from: HolderId, to: HolderId): Transaction? {
        val kind = if (to is HolderId.Sink) FlowKind.BURN else FlowKind.MOVE
        return book(deed, ledger.totalsAt(from).map { [item, count] -> Flow(item, count, from, to, kind) })
    }

    /**
     * Turns [ingredients] into [product]. A product left out leaves only its
     * ingredients, used up.
     *
     * @return `null` when there was nothing left to record.
     */
    public suspend fun craft(deed: Deed, ingredients: List<Ingredient>, product: Product): Transaction? {
        val kept = ingredients.filterNot { leftOut.covers(it.holder, it.itemKey) }
        if (leftOut.covers(product.holder, product.itemKey)) return book(deed, kept.map { it.used(FlowKind.BURN) })

        return ledger.atomically {
            val txn = nextTxnId()
            (val output, val consumed) = ledger.craft(kept, product, txn)
            val lots = consumed.flatMapIndexed(::lotsOf) + FlowLot(kept.size, output.id, product.quantity)
            append(txn, deed, craftFlows(kept, product), lots)
        }
    }

    /**
     * [holder] really has [actual]: what the ledger does not know of was the world's.
     *
     * @return what was missing.
     */
    public suspend fun topUp(deed: Deed, holder: HolderId, actual: Map<ItemKey, Long>): Map<ItemKey, Long> {
        val known = ledger.totalsAt(holder)
        val missing = actual.mapValues { [item, count] -> count - (known[item]?.raw ?: 0L) }.filterValues { it > 0L }
        val source = HolderId.Source(SourceKind.WORLDGEN)
        book(deed, missing.map { [item, count] -> Flow(item, Quantity(count), source, holder, FlowKind.MINT) })
        return missing
    }

    /**
     * Logs a row about [lots] without touching the ledger.
     */
    internal suspend fun note(deed: Deed, flows: List<Flow>, lots: List<FlowLot>): Transaction =
        append(nextTxnId(), deed, flows, lots)

    // The flow says how many, the lots say which ones
    private suspend fun apply(flow: Flow, txn: TxnId): List<LotPortion> = when (flow.kind) {
        FlowKind.MOVE, FlowKind.BURN -> ledger.move(
            from = flow.source,
            to = flow.destination,
            itemKey = flow.itemKey,
            quantity = flow.quantity,
            txn = txn,
        )

        FlowKind.MINT -> {
            val lot = ledger.mint(flow.destination, flow.itemKey, flow.quantity, txn)
            listOf(LotPortion(lot.id, flow.quantity))
        }

        FlowKind.TRANSFORM_IN, FlowKind.TRANSFORM_OUT -> error("A craft is not a flow to apply, it has craft().")
    }

    private suspend fun append(txn: TxnId, deed: Deed, flows: List<Flow>, lots: List<FlowLot>): Transaction {
        val transaction = Transaction(
            id = txn,
            seq = nextSeq(),
            epochMillis = deed.millis,
            cause = deed.cause,
            causedBy = deed.by?.takeUnless { !deed.cause.isBookkeeping && leftOut.holder(it) },
            flows = flows,
            lots = lots,
            at = deed.at,
        )
        log.append(transaction)
        return transaction
    }
}

private fun lotsOf(flow: Int, portions: List<LotPortion>): List<FlowLot> =
    portions.map { FlowLot(flow, it.lotId, it.quantity) }
