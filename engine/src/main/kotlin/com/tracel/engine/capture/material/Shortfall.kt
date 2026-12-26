package com.tracel.engine.capture.material

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.PendingBalances
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.Quantity

/**
 * Mints for everything [flows] take and the ledger does not have.
 *
 * The world is the source of truth: what left a holder was there, the ledger just
 * never saw it arrive (pre-plugin items, untracked transfers, a lagging snapshot,
 * or my fault).
 *
 * [mintable] must say no to a holder whose contents are only "not known yet": minting
 * there duplicates material once the delayed credit arrives. A shortfall at such a holder
 * throws, and the ledger stays as it was.
 *
 * Goes in order: a later flow can spend what an earlier one just brought.
 */
internal suspend fun LotLedger.coverShortfall(flows: List<Flow>, mintable: (HolderId) -> Boolean): List<Flow> {
    val balances = PendingBalances(this)
    val mints = ArrayList<Flow>()
    for ((itemKey, quantity, source, destination, kind) in flows) {
        if (kind != FlowKind.MINT) {
            val missing = quantity.raw - balances.balanceOf(source, itemKey)
            if (missing > 0L && mintable(source)) {
                mints += Flow(
                    itemKey = itemKey,
                    quantity = Quantity(missing),
                    source = HolderId.Source(if (source is HolderId.Entity) SourceKind.MOB_DROP else SourceKind.UNATTRIBUTED),
                    destination = source,
                    kind = FlowKind.MINT,
                )
                balances.add(source, itemKey, missing)
            }
            balances.take(source, itemKey, quantity.raw)
        }
        if (kind != FlowKind.BURN) balances.add(destination, itemKey, quantity.raw)
    }
    return mints
}
