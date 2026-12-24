package com.tracel.engine.rollback.ledger.undo

import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.isPseudo
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId

/**
 * What the holders still have to pay an undo with, as its steps are planned
 * one after another.
 */
internal class Balances(private val ledger: LotRepository) {
    private val stored = HashMap<Pair<HolderId, ItemKey>, Long>()
    private val planned = HashMap<Pair<HolderId, ItemKey>, Long>()
    private val takenOf = HashMap<Pair<HolderId, LotId>, Long>()

    /**
     * What [holder] has of [itemKey] after the steps planned so far.
     */
    suspend fun balanceOf(holder: HolderId, itemKey: ItemKey): Long {
        val account = holder to itemKey
        val now = stored.getOrPut(account) { ledger.totalOf(holder, itemKey) }
        return now + (planned[account] ?: 0L)
    }

    /**
     * Notes that a step brings [amount] of [itemKey] to [holder], or takes it if negative.
     */
    fun add(holder: HolderId, itemKey: ItemKey, amount: Long) {
        planned.merge(holder to itemKey, amount, Long::plus)
    }

    /**
     * Takes up to [wanted] out of [holder], but no more than is left there of [lot].
     *
     * @return how much that is, or `null` if nothing.
     */
    suspend fun take(holder: HolderId, itemKey: ItemKey, wanted: Quantity, lot: LotId?): Quantity? {
        val available = when {
            holder.isPseudo() -> lot?.let { ledger.placementOf(holder, it)?.remaining?.raw } ?: 0L
            lot == null -> balanceOf(holder, itemKey)
            else -> minOf(balanceOf(holder, itemKey), leftOf(lot, holder))
        }
        if (available <= 0L) return null

        val paid = minOf(available, wanted.raw)
        add(holder, itemKey, -paid)
        if (lot != null) takenOf.merge(holder to lot, paid, Long::plus)
        return Quantity(paid)
    }

    private suspend fun leftOf(lot: LotId, holder: HolderId): Long {
        var sum = 0L
        val frontier = ArrayDeque(listOf(lot))
        val seen = HashSet<LotId>()
        while (frontier.isNotEmpty()) {
            val id = frontier.removeFirst()
            if (!seen.add(id)) continue
            val placed = ledger.placementOf(holder, id)
            if (placed != null) {
                sum += placed.remaining.raw
            } else {
                for (edge in ledger.edgesFrom(id)) if (edge is LotEdge.Split) frontier += edge.child
            }
        }
        return sum - (takenOf[holder to lot] ?: 0L)
    }
}
