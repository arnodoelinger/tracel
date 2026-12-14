package com.tracel.engine.capture.material

import com.tracel.engine.ledger.LotLedger
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.holder.HolderId
import com.tracel.model.lot.LotPortion
import com.tracel.model.transaction.TxnId

/**
 * Applies one [flow] to the ledger and returns the portions that moved: the flow says how many,
 * the lots say which ones. Crafts go through [LotLedger.craft] instead.
 */
internal suspend fun LotLedger.apply(flow: Flow, txn: TxnId): List<LotPortion> =
    when (flow.kind) {
        FlowKind.MOVE -> move(flow.source, flow.destination, flow.itemKey, flow.quantity, txn)
        FlowKind.MINT -> listOf(LotPortion(mint(flow.destination, flow.itemKey, flow.quantity, txn).id, flow.quantity))
        FlowKind.BURN -> burn(flow.source, flow.itemKey, flow.quantity, (flow.destination as HolderId.Sink).kind, txn)
        FlowKind.TRANSFORM_IN, FlowKind.TRANSFORM_OUT -> notAFlowToApply()
    }

/**
 * Everything [from] had is now at [to]. A region thread cannot read the ledger, so it names
 * the pair and the storage thread works out the quantities.
 */
public suspend fun LotLedger.releaseFlows(from: HolderId, to: HolderId): List<Flow> =
    totalsAt(from).map { [itemKey, quantity] ->
        Flow(itemKey, quantity, from, to, if (to is HolderId.Sink) FlowKind.BURN else FlowKind.MOVE)
    }
