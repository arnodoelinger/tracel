package com.tracel.platform.common.rollback.items

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult

/**
 * What a move into or out of one holder could not do.
 *
 * Overflow: the ledger already credited it, so it must spill. Shortfall: the world still has it,
 * so it is named.
 */
internal class Moves {
    private val shortfall = LinkedHashMap<ItemKey, Long>()
    private val problems = LinkedHashSet<String>()
    val overflow = ArrayList<Stack>()

    val owed: Map<ItemKey, Long> get() = shortfall
    val reason: String?
        get() = (problems + shortfall.map { [key, amount] -> "${key.material} x$amount could not be removed" })
            .takeIf { it.isNotEmpty() }?.joinToString("; ")

    fun short(key: ItemKey, amount: Long) {
        if (amount > 0L) shortfall.merge(key, amount, Long::plus)
    }

    fun forgive(key: ItemKey, amount: Long) {
        val left = (shortfall[key] ?: return) - amount
        if (left > 0L) shortfall[key] = left else shortfall.remove(key)
    }

    fun problem(text: String) {
        problems += text
    }

    /**
     * [reason] as a failed apply that names exactly what could not be taken.
     */
    fun failure(): ApplyResult.Failed? = reason?.let { ApplyResult.Failed(it, LinkedHashMap(shortfall)) }
}
