package com.tracel.platform.common.rollback.items

import com.tracel.engine.model.item.ItemKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Stacks one restore took out of the world, handed to its gives of the same key.
 *
 * The key forgot the wear, so only the stack that was really taken still knows it.
 *
 * A template is a free repair.
 */
internal class WornStacks {
    private val taken = ConcurrentHashMap<ItemKey, ConcurrentLinkedQueue<Stack>>()

    fun took(stack: Stack) {
        if (stack.damage != null) taken.computeIfAbsent(stack.key) { ConcurrentLinkedQueue() } += stack
    }

    /**
     * Real stacks for [amount] of [key], as many as there are.
     */
    fun next(key: ItemKey, amount: Long): List<Stack> = buildList {
        var left = amount
        while (left > 0L) {
            val stack = taken[key]?.poll() ?: break
            add(stack)
            left -= stack.count
        }
    }
}
