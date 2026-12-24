package com.tracel.engine.model.item

/**
 * Combines item quantities from two views of the same holder.
 */
public fun Map<ItemKey, Long>.mergedWith(other: Map<ItemKey, Long>): Map<ItemKey, Long> {
    // Not "+" here because on a map that replaces the left side's count instead of
    // adding to it, which turns a player holding, for example, four planks in the
    // grid and four in a pocket into a player holding four.
    if (other.isEmpty()) return this
    if (isEmpty()) return other
    val totals = toMutableMap()
    for ([key, quantity] in other) totals[key] = (totals[key] ?: 0L) + quantity
    return totals
}

/**
 * @return the items lost when changing from [this] to [other].
 */
public fun Map<ItemKey, Long>.lostRelativeTo(other: Map<ItemKey, Long>): Map<ItemKey, Long> =
    keys.mapNotNull { key ->
        val lost = (this[key] ?: 0L) - (other[key] ?: 0L)
        if (lost > 0) key to lost else null
    }.toMap()

/**
 * What a creative click put into a cargo tile out of thin air.
 *
 * Creative keeps what it puts in, so the gain pairs with nobody. Booked as a plain
 * gain on a tile the differ has not seen yet, it became a gap correction, and rollback
 * never takes those out: the book stayed in the lectern for good.
 *
 * A swap paid with what it took out and pairs like any move.
 *
 * @return what the tile gained, or nothing if it also gave something up.
 */
public fun creativeGains(before: Map<ItemKey, Long>, after: Map<ItemKey, Long>): Map<ItemKey, Long> {
    if (before.any { [itemKey, qty] -> (after[itemKey] ?: 0L) < qty }) return emptyMap()
    return after.mapNotNull { [itemKey, qty] ->
        (qty - (before[itemKey] ?: 0L)).takeIf { it > 0L }?.let { itemKey to it }
    }.toMap()
}
