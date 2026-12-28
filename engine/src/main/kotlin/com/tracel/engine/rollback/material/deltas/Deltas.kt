package com.tracel.engine.rollback.material.deltas

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey

/**
 * What each holder gains and loses, a loss being negative.
 */
public typealias Deltas = Map<HolderId, Map<ItemKey, Long>>

/**
 * The part of these deltas whose amounts are [wanted], without the holders that have none.
 */
internal inline fun Deltas.only(crossinline wanted: (Long) -> Boolean): Deltas =
    mapValues { [_, moved] -> moved.filterValues { wanted(it) } }.filterValues { it.isNotEmpty() }

/**
 * The part of these deltas whose holders are of kind [H].
 */
internal inline fun <reified H : HolderId> Deltas.heldBy(): Map<H, Map<ItemKey, Long>> {
    val out = LinkedHashMap<H, Map<ItemKey, Long>>()
    for ([holder, moved] in this) if (holder is H) out[holder] = moved
    return out
}

/**
 * Adds [amount] of [itemKey] to what [holder] is down for, a debit being negative.
 */
internal fun MutableMap<HolderId, MutableMap<ItemKey, Long>>.addDelta(holder: HolderId, itemKey: ItemKey, amount: Long) {
    getOrPut(holder) { mutableMapOf() }.merge(itemKey, amount, Long::plus)
}

/**
 * How many times somebody has to be served: taking and giving are two.
 */
internal fun Deltas.moves(): Long =
    values.sumOf { moved -> (if (moved.values.any { it < 0L }) 1L else 0L) + if (moved.values.any { it > 0L }) 1L else 0L }
