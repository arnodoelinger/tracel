package com.tracel.engine.rollback.job

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The one place a rollback or an undo runs in, and who is in it.
 */
public class RollbackSlot {
    private val claimed = AtomicBoolean()
    private val running = AtomicInteger()
    private val records = ConcurrentHashMap<Any, Long>()

    public val isBusy: Boolean get() = claimed.get() || running.get() > 0
    public val applying: List<Long> get() = records.values.toList()

    /**
     * Takes the slot for everything from planning to the report.
     * Checking [isBusy] and then launching let two admins a second apart both through.
     *
     * @return `false` when another one holds it.
     */
    public fun claim(): Boolean = claimed.compareAndSet(false, true)

    /**
     * Hands back the slot [claim] took.
     */
    public fun release() {
        claimed.set(false)
    }

    internal inline fun <T> running(work: () -> T): T {
        running.incrementAndGet()
        try {
            return work()
        } finally {
            running.decrementAndGet()
        }
    }

    internal inline fun <T> applying(size: Long, work: () -> T): T = running {
        val token = Any()
        records[token] = size
        try {
            work()
        } finally {
            records.remove(token)
        }
    }
}
