package com.tracel.platform.common.command.data

import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.util.text.send
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Something long that one person starts and anyone may stop.
 *
 * Its messages are under [key].
 */
internal class Running(private val key: String) {
    private val running = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)

    /**
     * Whether it was free to start.
     */
    fun start(): Boolean = running.compareAndSet(false, true).also { if (it) stopping.set(false) }

    /**
     * It is over, one way or another.
     */
    fun end() = running.set(false)

    /**
     * Whether someone asked it to stop.
     */
    fun stopping(): Boolean = stopping.get()

    /**
     * Asks it to stop, and tells [caller] so.
     */
    fun stop(caller: Caller) {
        if (!running.get()) return caller.send("$key.not_running")
        stopping.set(true)
        caller.send("$key.stop")
    }
}
