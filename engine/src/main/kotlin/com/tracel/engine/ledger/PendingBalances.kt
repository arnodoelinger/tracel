package com.tracel.engine.ledger

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey

/**
 * What a list of flows would leave in each account if they were applied in order,
 * without applying them.
 *
 * The ledger is read once per account; everything after that is the flows'
 * own credits and debits.
 */
internal class PendingBalances(private val ledger: LotLedger) {
    private val pending = mutableMapOf<Pair<HolderId, ItemKey>, Long>()
    private val known = mutableMapOf<Pair<HolderId, ItemKey>, Long>()

    /**
     * @return the balance of [holder] and [itemKey], including any pending credits.
     */
    suspend fun balanceOf(holder: HolderId, itemKey: ItemKey): Long {
        val account = holder to itemKey
        val actual = known[account] ?: ledger.totalOf(holder, itemKey).also { known[account] = it }
        return actual + pending.getOrDefault(account, 0L)
    }

    /**
     * Takes [amount] of [itemKey] from [holder].
     *
     * Throws if there is less.
     */
    suspend fun take(holder: HolderId, itemKey: ItemKey, amount: Long) {
        val available = balanceOf(holder, itemKey)
        check(available >= amount) {
            "Insufficient balance at $holder for $itemKey: needed $amount, have $available."
        }
        add(holder, itemKey, -amount)
    }

    /**
     * Adds [amount], which is negative for a debit, to the pending balance
     * of [holder] and [itemKey].
     */
    fun add(holder: HolderId, itemKey: ItemKey, amount: Long) {
        pending.merge(holder to itemKey, amount, Long::plus)
    }
}
