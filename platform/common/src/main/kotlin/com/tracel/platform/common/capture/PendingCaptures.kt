package com.tracel.platform.common.capture

import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.server.Ticks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds

/**
 * Tracks captures accepted but not yet written.
 *
 * Counted per generation: [await] waits for what was owed before it was called, never
 * for the steady stream owed after. A single counter needed a moment of total silence,
 * and a busy server has none, so every rollback sat out the whole timeout.
 */
public open class PendingCaptures(
    private val ticks: Ticks,
    private val scope: CoroutineScope,
    private val unit: UnitOfWork,
) {
    private val generation = AtomicLong()
    private val outstanding = ConcurrentHashMap<Long, AtomicInteger>()

    /**
     * Marks a capture as pending. Hand the ticket back to [done].
     */
    public fun owed(): Long {
        val ticket = generation.get()
        outstanding.computeIfAbsent(ticket) { AtomicInteger() }.incrementAndGet()
        return ticket
    }

    /**
     * [owed] with the ticket kept inside. Prefer it: the ticket cannot be closed
     * twice or forgotten.
     */
    public fun owe(): Owed = Owed(this, owed())

    /**
     * Runs [work] in the background; a flush waits for it.
     */
    public fun launch(work: suspend CoroutineScope.() -> Unit): Job {
        val owed = owe()
        return scope.launch(block = work).also { it.invokeOnCompletion { owed.release() } }
    }

    /**
     * Hands [work] to storage in one transaction; a flush waits for it.
     */
    public fun write(work: suspend () -> Unit) {
        launch { unit.atomically { work() } }
    }

    /**
     * Runs [work] where the chunk ticks, so many [ticks] on; a flush waits for it.
     */
    public fun later(world: WorldId, chunkX: Int, chunkZ: Int, ticks: Long = 1L, work: () -> Unit) {
        val owed = owe()
        try {
            val _ = this.ticks.later(world, chunkX, chunkZ, ticks) { owed.run(work) }
        } catch (e: Throwable) {
            owed.release()
            throw e
        }
    }

    /**
     * Runs [work] where the block [at] ticks, so many [ticks] on; a flush waits for it.
     */
    public fun later(at: BlockPos, ticks: Long = 1L, work: () -> Unit): Unit =
        later(at.world, at.x shr 4, at.z shr 4, ticks, work)

    /**
     * How many captures are accepted and not yet written, right now.
     */
    public fun owedNow(): Int = outstanding.values.sumOf { it.get().coerceAtLeast(0) }

    /**
     * Marks the capture [ticket] belongs to as written.
     */
    public fun done(ticket: Long) {
        outstanding.computeIfAbsent(ticket) { AtomicInteger() }.decrementAndGet()
    }

    /**
     * Waits for every capture owed before this call, up to [timeoutMs].
     *
     * @return `true` if all of them were written.
     */
    public suspend fun await(timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val upTo = generation.getAndIncrement()
        outstanding.entries.removeIf { it.key < upTo - 1 && it.value.get() <= 0 }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (owedUpTo(upTo) && System.currentTimeMillis() < deadline) {
            delay(POLL_MS.milliseconds)
        }
        return !owedUpTo(upTo)
    }

    private fun owedUpTo(upTo: Long): Boolean = outstanding.any { [ticket, count] -> ticket <= upTo && count.get() > 0 }

    companion {
        private const val DEFAULT_TIMEOUT_MS = 2_000L
        private const val POLL_MS = 1L
    }
}

/**
 * One capture owed to [PendingCaptures]. Closed once, however many paths try.
 */
public class Owed internal constructor(private val pending: PendingCaptures, private val ticket: Long) {
    private val open = AtomicBoolean(true)

    /**
     * Releases the ticket.
     */
    public fun release() {
        if (open.compareAndSet(true, false)) pending.done(ticket)
    }

    /**
     * Runs [work] and closes the ticket after it, thrown or not.
     */
    public inline fun <T> run(work: () -> T): T = try {
        work()
    } finally {
        release()
    }
}
