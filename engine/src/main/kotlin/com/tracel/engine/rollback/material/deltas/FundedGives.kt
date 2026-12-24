package com.tracel.engine.rollback.material.deltas

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.rollback.material.deltas.Deltas

/**
 * Gives after the takes that funded them fell short: [funded] goes out,
 * [withheld] does not, [unspent] found no give.
 */
public class FundedGives(
    public val funded: Deltas,
    public val withheld: Deltas,
    public val unspent: Map<ItemKey, Long>,
)

/**
 * Cuts [short] out of [gives]: piles first, since a pile that is not respawned
 * costs nothing else, then the rest.
 *
 * Holders that are not a place items physically sit in take no part.
 */
public fun withholdUnfunded(gives: Deltas, short: Map<ItemKey, Long>): FundedGives {
    if (short.isEmpty()) return FundedGives(gives, emptyMap(), emptyMap())
    val left = LinkedHashMap(short)
    val funded = LinkedHashMap<HolderId, Map<ItemKey, Long>>()
    val withheld = LinkedHashMap<HolderId, Map<ItemKey, Long>>()
    fun order(holder: HolderId): Int = when (holder) {
        is HolderId.ItemEntity -> 0
        is HolderId.Entity -> 1
        is HolderId.Block -> 2
        is HolderId.PlayerStash -> 3
        is HolderId.Player -> 4
        is HolderId.Custom -> 5
        else -> 6
    }
    for ([holder, itemDeltas] in gives.entries.sortedBy { order(it.key) }) {
        if (order(holder) == 6) {
            funded[holder] = itemDeltas
            continue
        }
        val kept = LinkedHashMap<ItemKey, Long>()
        val cut = LinkedHashMap<ItemKey, Long>()
        for ([key, amount] in itemDeltas) {
            val owed = left[key] ?: 0L
            val take = minOf(owed, amount)
            if (take > 0L) {
                left[key] = owed - take
                cut[key] = take
            }
            if (amount > take) kept[key] = amount - take
        }
        if (kept.isNotEmpty()) funded[holder] = kept
        if (cut.isNotEmpty()) withheld[holder] = cut
    }
    return FundedGives(funded, withheld, left.filterValues { it > 0L })
}
