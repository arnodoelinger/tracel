package com.tracel.platform.paper.listener.support.guard

import com.tracel.model.world.BlockPos
import com.tracel.platform.paper.util.concurrent.GameClock
import com.tracel.platform.paper.util.concurrent.ThreadFlag
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private const val WRITTEN_TTL_TICKS = 20L
private const val WRITTEN_KEPT = 1 shl 20
private const val FULL_SWEEPS_PER_TTL = 10L

/**
 * A world guard that tracks when the plugin is restoring blocks and when blocks
 * were last written.
 *
 * This class is thread-safe.
 */
class SelfManagedWorldGuard {
    val isRestoring: Boolean get() = active.isSet

    private val active = ThreadFlag()
    private val written = WrittenPositions(WRITTEN_TTL_TICKS, WRITTEN_KEPT)

    @Volatile
    var onWrote: ((Iterable<BlockPos>) -> Unit)? = null

    @Volatile
    var onRestore: (() -> Unit)? = null

    /**
     * Sets the flag for the duration of [action], restoring it afterward.
     */
    fun <T> whileRestoring(action: () -> T): T = active.during(action)

    /**
     * Sets the flag without a block, for a restore that spans ticks and must drop it between them.
     * Pair with [leave], passing back what this returned.
     */
    fun enter(): Boolean {
        onRestore?.invoke()
        return active.enter()
    }

    /**
     * Restores the flag to what [enter] returned.
     */
    fun leave(previous: Boolean) {
        active.leave(previous)
        onRestore?.invoke()
    }

    /**
     * Marks [cells] as written, so that listeners can ignore them. The mark expires after a second of game time.
     *
     * This is used for the same reason as [isRestoring].
     */
    fun wrote(cells: Iterable<BlockPos>, tick: Long = GameClock.now()) {
        written.putAll(cells, tick)
        onWrote?.invoke(cells)
    }

    fun wroteSince(cell: BlockPos, readTick: Long): Boolean =
        written.wroteSince(cell, readTick)
}

private class WrittenPositions(
    private val ttl: Long,
    private val capacity: Int,
) {
    private val entries = ConcurrentHashMap<BlockPos, Long>()
    private val sweptAt = AtomicLong(GameClock.now())
    private val fullSweptAt = AtomicLong(0L)

    fun putAll(keys: Iterable<BlockPos>, timestamp: Long) {
        val now = GameClock.now()

        if (entries.size >= capacity) sweepFull(now)

        for (key in keys) {
            if (entries.containsKey(key) || entries.size < capacity) {
                entries[key] = timestamp
            } else {
                entries.computeIfPresent(key) { _, _ -> timestamp }
            }
        }

        sweep(now)
    }

    fun wroteSince(key: BlockPos, readTick: Long): Boolean {
        val timestamp = entries[key] ?: return false

        if (GameClock.now() - timestamp > ttl) {
            removeIfExpired(key)
            return false
        }

        return timestamp >= readTick
    }

    private fun removeIfExpired(key: BlockPos) {
        val now = GameClock.now()

        entries.computeIfPresent(key) { _, timestamp ->
            if (now - timestamp > ttl) null else timestamp
        }
    }

    private fun sweepFull(now: Long) {
        val previous = fullSweptAt.get()
        if (now - previous < ttl / FULL_SWEEPS_PER_TTL) return
        if (!fullSweptAt.compareAndSet(previous, now)) return

        sweep(now, force = true)
    }

    private fun sweep(now: Long, force: Boolean = false) {
        val previous = sweptAt.get()
        if (!force && now - previous < ttl) return
        if (!sweptAt.compareAndSet(previous, now)) return

        for ((key, value) in entries) {
            if (now - value <= ttl) continue

            entries.computeIfPresent(key) { _, current ->
                if (now - current > ttl) null else current
            }
        }
    }
}
