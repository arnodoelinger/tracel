package com.tracel.engine.capture.material

import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.log.TransactionLog
import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.flow.FlowLot
import com.tracel.model.flow.HolderDelta
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.holder.SourceKind
import com.tracel.model.log.Seq
import com.tracel.model.lot.Product
import com.tracel.model.transaction.Transaction
import com.tracel.model.transaction.TxnId
import com.tracel.model.world.BlockPos

/**
 * Balances inventory deltas, applies them to the ledger, and logs one [Transaction].
 */
public class Recorder(
    private val ledger: LotLedger,
    private val log: TransactionLog,
    private val nextTxnId: suspend () -> TxnId,
    private val leftOut: LeftOut = LeftOut.nothing,
    private val nextSeq: suspend () -> Seq,
) {
    /**
     * @return `null` when nothing moved — an empty diff is not a transaction.
     *
     * [mintShortfall] is for callers stating physical truth they watched happen. It names
     * the holders whose ignorance is permanent.
     *
     * @see shortfallMints
     */
    public suspend fun record(
        deltas: List<HolderDelta>,
        epochMillis: Long,
        cause: CauseKind,
        causedBy: HolderId?,
        at: BlockPos? = null,
        mintShortfall: ((HolderId) -> Boolean)? = null,
    ): Transaction? =
        recordDirect(deltas.toFlows(), epochMillis, cause, causedBy, at, mintShortfall)

    /**
     * [recordCraft] without what is left out. A product left out leaves only its
     * ingredients, used up.
     *
     * @return `null` when there was nothing left to record. The product's lot is the last one otherwise.
     */
    public suspend fun recordKeptCraft(
        ingredients: List<Ingredient>,
        product: Product,
        epochMillis: Long,
        causedBy: HolderId?,
        at: BlockPos? = null,
        cause: CauseKind = CauseKind.CRAFT,
    ): Transaction? {
        val kept = ingredients.filterNot { leftOut.item(it.itemKey) || leftOut.holder(it.holder) }
        if (!leftOut.item(product.itemKey) && !leftOut.holder(product.holder)) {
            return recordCraft(
                ingredients = kept,
                product = product,
                epochMillis = epochMillis,
                causedBy = causedBy?.takeUnless(leftOut::holder),
                at = at,
                cause = cause,
            )
        }
        val used = kept.map { (val holder, val itemKey, val quantity) ->
            Flow(
                itemKey = itemKey,
                quantity = quantity,
                source = holder,
                destination = HolderId.Sink(SinkKind.CRAFT_CONSUME),
                kind = FlowKind.BURN,
            )
        }
        return recordDirect(used, epochMillis, cause, causedBy, at)
    }

    /**
     * Crafts through the ledger. Ingredients are already resolved, so
     * the balancer is skipped.
     */
    public suspend fun recordCraft(
        ingredients: List<Ingredient>,
        product: Product,
        epochMillis: Long,
        causedBy: HolderId?,
        at: BlockPos? = null,
        cause: CauseKind = CauseKind.CRAFT,
    ): Transaction =
        ledger.atomically {
            val txn = nextTxnId()
            (val output, val consumed) = ledger.craft(ingredients, product, txn)

            val lots = consumed.flatMapIndexed { i, portions ->
                portions.map { FlowLot(i, it.lotId, it.quantity) }
            } + FlowLot(ingredients.size, output.id, product.quantity)

            Transaction(
                id = txn,
                seq = nextSeq(),
                epochMillis = epochMillis,
                cause = cause,
                causedBy = causedBy,
                flows = craftFlows(ingredients, product),
                lots = lots,
                at = at,
            ).also { log.append(it) }
        }

    /**
     * Logs [flows] as-is, but for what is left out. Use when the caller already knows the moves and
     * balancing would get them wrong.
     */
    public suspend fun recordDirect(
        flows: List<Flow>,
        epochMillis: Long,
        cause: CauseKind,
        causedBy: HolderId?,
        at: BlockPos? = null,
        mintShortfall: ((HolderId) -> Boolean)? = null,
    ): Transaction? {
        if (cause.isBookkeeping) return append(flows, epochMillis, cause, causedBy, at, mintShortfall)
        return append(
            flows = flows.mapNotNull(leftOut::trim),
            epochMillis = epochMillis,
            cause = cause,
            causedBy = causedBy?.takeUnless(leftOut::holder),
            at = at,
            mintShortfall = mintShortfall,
        )
    }

    private suspend fun append(
        flows: List<Flow>,
        epochMillis: Long,
        cause: CauseKind,
        causedBy: HolderId?,
        at: BlockPos?,
        mintShortfall: ((HolderId) -> Boolean)?,
    ): Transaction? =
        if (flows.isEmpty()) null else ledger.atomically {
            // Prepended: the mint has to land before the withdrawal that needs it,
            // and it belongs in the logged flows so the row says where the material came from.
            val all = if (mintShortfall == null) flows else ledger.shortfallMints(flows, mintShortfall) + flows
            ledger.checkAllWithdrawalsSatisfiable(all)

            val txn = nextTxnId()
            val lots = all.flatMapIndexed { i, flow ->
                ledger.apply(flow, txn).map { FlowLot(i, it.lotId, it.quantity) }
            }

            Transaction(
                id = txn,
                seq = nextSeq(),
                epochMillis = epochMillis,
                cause = cause,
                causedBy = causedBy,
                flows = all,
                lots = lots,
                at = at,
            ).also { log.append(it) }
        }
}

/**
 * Flows a craft would log: ingredients consumed, product minted.
 */
private fun craftFlows(ingredients: List<Ingredient>, product: Product): List<Flow> =
    ingredients.map { (val holder, val itemKey, val quantity) ->
        Flow(
            itemKey = itemKey,
            quantity = quantity,
            source = holder,
            destination = HolderId.Sink(SinkKind.CRAFT_CONSUME),
            kind = FlowKind.TRANSFORM_IN
        )
    } + Flow(
        itemKey = product.itemKey,
        quantity = product.quantity,
        source = HolderId.Source(SourceKind.CRAFT),
        destination = product.holder,
        kind = FlowKind.TRANSFORM_OUT
    )
