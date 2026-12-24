package com.tracel.engine.rollback.ledger.plan

/**
 * Lets something be tried and taken back whole if it does not work out. Attempts nest.
 */
internal class Attempts {
    private val undo = ArrayList<() -> Unit>()
    private var running = 0

    /**
     * Whatever [block] noted with [onFailure] is undone if it comes to `null`.
     */
    fun <T : Any> attempt(block: () -> T?): T? {
        val mark = undo.size
        running++
        val result = block()
        running--
        if (result == null) while (undo.size > mark) undo.removeLast()()
        if (running == 0) undo.clear()
        return result
    }

    /**
     * Notes how to take back a change just made. Outside an attempt a change is for good.
     */
    fun onFailure(takeBack: () -> Unit) {
        if (running > 0) undo += takeBack
    }
}
