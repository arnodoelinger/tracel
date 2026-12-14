package com.tracel.engine.capture.material

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.PendingBalances
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SourceKind
import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity

/**
 * Mint flows for every withdrawal in [flows] that the ledger cannot satisfy. The world is the
 * source of truth: what left a holder was there, the ledger just never saw it arrive
 * (pre-plugin items, untracked transfers, a lagging snapshot, or my fault).
 *
 * [mintable] must say no to a holder whose contents are only "not known yet": minting there
 * duplicates material once the delayed credit arrives.
 */
internal suspend fun LotLedger.shortfallMints(
    flows: List<Flow>,
    mintable: (HolderId) -> Boolean,
): List<Flow> = atomically {
    val balances = PendingBalances(this)
    val mints = mutableListOf<Flow>()

    flows.walk(
        debit = { holder, itemKey, amount ->
            if (holder !is HolderId.Source && holder !is HolderId.Sink && mintable(holder)) {
                val missing = amount - balances.balanceOf(holder, itemKey)
                if (missing > 0L) {
                    mints += Flow(
                        itemKey = itemKey,
                        quantity = Quantity(missing),
                        source = HolderId.Source(SourceKind.UNATTRIBUTED),
                        destination = holder,
                        kind = FlowKind.MINT
                    )
                    balances.add(holder, itemKey, missing)
                }
            }
            balances.add(holder, itemKey, -amount)
        },
        credit = balances::add,
    )
    mints
}

/**
 * Fails the whole set if any withdrawal would overdraw, without mutating the ledger.
 *
 * Walks [flows] in order: a later move can spend what an earlier one just deposited.
 */
internal suspend fun LotLedger.checkAllWithdrawalsSatisfiable(flows: List<Flow>): Unit = atomically {
    val balances = PendingBalances(this)

    flows.walk(
        debit = { holder, itemKey, amount ->
            val available = balances.balanceOf(holder, itemKey)
            check(available >= amount) {
                "Insufficient balance at $holder for $itemKey: needed $amount, have $available."
            }
            balances.add(holder, itemKey, -amount)
        },
        credit = balances::add,
    )
}

/**
 * Walks [this] in order and says, for each flow, which account loses and which gains.
 *
 * A move debits its source and credits its destination, a burn only debits, a mint only credits.
 * Crafts are not flows to apply generically: they come from the ledger's own craft.
 */
private suspend fun List<Flow>.walk(
    debit: suspend (HolderId, ItemKey, Long) -> Unit,
    credit: (HolderId, ItemKey, Long) -> Unit,
) {
    for ((itemKey, quantity, source, destination, kind) in this) {
        when (kind) {
            FlowKind.MOVE -> {
                debit(source, itemKey, quantity.raw)
                credit(destination, itemKey, quantity.raw)
            }

            FlowKind.BURN -> debit(source, itemKey, quantity.raw)
            FlowKind.MINT -> credit(destination, itemKey, quantity.raw)
            FlowKind.TRANSFORM_IN, FlowKind.TRANSFORM_OUT -> notAFlowToApply()
        }
    }
}

internal fun notAFlowToApply(): Nothing =
    error("Not a flow to apply generically.")
