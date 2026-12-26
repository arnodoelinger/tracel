package com.tracel.platform.common.rollback.items

/**
 * One after another, as if they were one.
 */
public class JoinedSlots(private val first: Slots, private val second: Slots) : Slots {
    override val size: Int get() = first.size + second.size
    override fun get(slot: Int): Stack? = at(slot) { slots, own -> slots[own] }
    override fun set(slot: Int, stack: Stack?): Unit = at(slot) { slots, own -> slots[own] = stack }
    override fun limit(slot: Int, stack: Stack): Int = at(slot) { slots, own -> slots.limit(own, stack) }
    override fun slotsFor(stack: Stack): Iterable<Int> = first.slotsFor(stack) + second.slotsFor(stack).map { it + first.size }

    private inline fun <T> at(slot: Int, work: (Slots, Int) -> T): T =
        if (slot < first.size) work(first, slot) else work(second, slot - first.size)
}
