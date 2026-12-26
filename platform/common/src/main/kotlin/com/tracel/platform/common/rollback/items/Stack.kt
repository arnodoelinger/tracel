package com.tracel.platform.common.rollback.items

import com.tracel.api.item.GameItem
import com.tracel.engine.model.item.ItemKey

/**
 * So many of one item. It never changes; what looks like a change is another one.
 */
public interface Stack {
    public val key: ItemKey
    public val count: Int
    public val max: Int // In one slot
    public val name: String
    public val damage: Int? // null if it does not wear
    public val canCarry: Boolean
    public val carried: List<Stack> // What is inside: a bundle, a loaded crossbow
    public val game: GameItem

    public fun of(count: Int): Stack
    public fun worn(damage: Int): Stack
    public fun carrying(stacks: List<Stack>): Stack

    /**
     * Whether both fit into one slot together.
     */
    public infix fun stacksWith(other: Stack): Boolean

    /**
     * It as bytes, with its wear.
     */
    public fun form(): ByteArray
}

/**
 * So many of this, cut into stacks the game allows.
 */
internal fun Stack.stacks(amount: Long): List<Stack> = buildList {
    var left = amount
    while (left > 0L) {
        val many = minOf(left, max.coerceAtLeast(1).toLong())
        add(of(many.toInt()))
        left -= many
    }
}

/**
 * How many of each item these are, with everything inside of them.
 */
internal fun Iterable<Stack>.totals(): Map<ItemKey, Long> = HashMap<ItemKey, Long>().also { totals ->
    for (stack in this) stack.addTo(totals, stack.count.toLong())
}

private fun Stack.addTo(totals: MutableMap<ItemKey, Long>, many: Long) {
    val _ = totals.merge(key, many, Long::plus)
    for (inside in carried) inside.addTo(totals, inside.count * many)
}
