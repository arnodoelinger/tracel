package com.tracel.engine.rollback.material.deltas

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult

/**
 * What each key's takes fell short by, as the holders reported it.
 *
 * A holder that says nothing itemized took nothing.
 */
public fun shortfallOf(
    takes: Deltas,
    results: List<Pair<HolderId, ApplyResult>>,
): Map<ItemKey, Long> {
    val out = LinkedHashMap<ItemKey, Long>()
    for ([holder, result] in results) {
        val failed = result as? ApplyResult.Failed ?: continue
        val asked = takes[holder] ?: continue
        val short = failed.short ?: asked.mapValues { -it.value }
        for ([key, amount] in short) {
            val owed = -(asked[key] ?: continue)
            if (amount > 0L) out.merge(key, minOf(amount, owed), Long::plus)
        }
    }
    return out
}
