package com.tracel.platform.common.rollback.items

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.util.runtime.Warnings
import java.nio.ByteBuffer
import java.util.logging.Logger

private val rebuilt: Cache<ByteBuffer, Stack> = Caffeine.newBuilder().maximumSize(4_096).build()

/**
 * Moves things in and out of the slots of one restore.
 */
internal class Exchange(
    private val server: LiveServer,
    private val forms: Map<ItemKey, ByteArray>,
    val worn: WornStacks = WornStacks(),
) {
    /**
     * Applies [deltas] to [slots], takes first. [layout] says where things were.
     */
    fun move(slots: Slots, deltas: Map<ItemKey, Long>, moves: Moves, layout: Map<Int, Pair<ItemKey, Long>> = emptyMap()) {
        for ([key, delta] in deltas) if (delta < 0L) {
            val left = slots.take(key, -delta, out = worn::took) { loose ->
                moves.overflow += loose.stacks(slots.give(loose, loose.count.toLong()))
            }
            moves.short(key, left)
        }
        for ([key, delta] in deltas) if (delta > 0L) {
            val before = layout.filterValues { it.first == key }.mapValues { it.value.second }
            for (stack in stacks(key, delta, moves)) {
                moves.overflow += stack.stacks(slots.give(stack, stack.count.toLong(), before.roomIn(slots)))
            }
        }
    }

    /**
     * What is still owed, out of [slots] too: a cursor, an open grid.
     */
    fun takeOwed(slots: Slots, moves: Moves) {
        for ([key, owed] in moves.owed.toMap()) {
            val left = slots.take(key, owed, out = worn::took, loose = moves.overflow::add)
            moves.forgive(key, owed - left)
        }
    }

    /**
     * All that [deltas] give, as stacks for the ground.
     */
    fun spill(deltas: Map<ItemKey, Long>, moves: Moves) {
        for ([key, delta] in deltas) if (delta > 0L) moves.overflow += stacks(key, delta, moves)
    }

    /**
     * [amount] of [key]: the worn ones that were taken, then new ones.
     */
    fun stacks(key: ItemKey, amount: Long, moves: Moves): List<Stack> {
        val real = worn.next(key, amount)
        val left = amount - real.sumOf { it.count.toLong() }
        if (left <= 0L) return real
        val fresh = fresh(key)
        if (fresh == null) moves.problem("${key.material} is not an item this server can build")
        return real + fresh?.stacks(left).orEmpty()
    }

    private fun fresh(key: ItemKey): Stack? {
        val form = forms[key] ?: return server.stack(key)
        val cached = ByteBuffer.wrap(form)
        rebuilt.getIfPresent(cached)?.let { return it }
        val stack = runCatching { server.stack(form) }.getOrNull()
        if (stack == null) {
            Warnings.once(logger, "form:$key") { "Stored form of $key no longer deserializes on this server. Restoring it plain." }
            return server.stack(key)
        }
        rebuilt.put(cached, stack)
        return stack
    }

    companion {
        private val logger = Logger.getLogger(Exchange::class.java.name)
    }
}

// What an earlier stack of the same give already filled is not free any more
private fun Map<Int, Long>.roomIn(slots: Slots): Map<Int, Long> =
    mapValues { [slot, many] -> many - (if (slot < slots.size) slots[slot]?.count ?: 0 else 0) }.filterValues { it > 0L }
