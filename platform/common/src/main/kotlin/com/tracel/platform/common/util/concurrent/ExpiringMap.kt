package com.tracel.platform.common.util.concurrent

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private const val FULL_SWEEPS_PER_TTL = 10L

/**
 * A concurrent map whose entries expire after [ttl] on [clock]: milliseconds by default, or game ticks
 * for a [tickMap], which does not stretch when the server lags.
 *
 * Expired entries are never returned. Reads remove stale entries, while writes periodically
 * sweep the map to reclaim entries that are no longer accessed.
 */
public class ExpiringMap<K : Any, V : Any>(
    private val ttl: Long,
    private val capacity: Int = Int.MAX_VALUE,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry<V>(val value: V, val at: Long)

    private val entries = ConcurrentHashMap<K, Entry<V>>()
    private val sweptAt = AtomicLong(clock())
    private val fullSweptAt = AtomicLong(0L)

    public val size: Int get() = entries.size

    /**
     * Stores [value] under [key].
     *
     * @return the value or `false` when a new key could not be stored.
     */
    public fun put(key: K, value: V, now: Long = clock()): Boolean {
        val stored = store(key, value, now)
        sweep(now)
        return stored
    }

    /**
     * Stores [value] under every key in [keys] using the same timestamp.
     */
    public fun putAll(keys: Iterable<K>, value: V, now: Long = clock()) {
        for (key in keys) store(key, value, now)
        sweep(now)
    }

    /**
     * Stores [value] only when [key] is absent or expired.
     *
     * @return `true` when the value was stored.
     */
    public fun putIfAbsent(key: K, value: V, now: Long = clock()): Boolean {
        // Approximate because we need to avoid serializing concurrent writers
        val room = entries.size < capacity
        var stored = false
        entries.compute(key) { _, existing ->
            stored = false
            when {
                existing != null && now - existing.at <= ttl -> existing
                existing == null && !room -> null
                else -> Entry(value, now).also { stored = true }
            }
        }
        sweep(now)
        return stored
    }

    /**
     * @return the value for [key], or `null` when it is absent or expired.
     */
    public operator fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (clock() - entry.at > ttl) {
            entries.remove(key, entry)
            return null
        }
        return entry.value
    }

    /**
     * Forgets everything.
     *
     * For tests and for a reload.
     */
    public fun clear() {
        entries.clear()
    }

    /**
     * @return the value for [key], or `null` when it is absent or expired.
     */
    public fun remove(key: K): V? {
        val entry = entries.remove(key) ?: return null
        return entry.value.takeIf { clock() - entry.at <= ttl }
    }

    /**
     * @return whether [key] has a non-expired value.
     */
    public operator fun contains(key: K): Boolean = get(key) != null

    /**
     * Calls [action] for every non-expired entry.
     */
    public fun forEachFresh(action: (K, V) -> Unit) {
        val now = clock()
        for ([key, entry] in entries) {
            if (now - entry.at > ttl) continue
            action(key, entry.value)
        }
    }

    private fun store(key: K, value: V, now: Long): Boolean {
        if (entries.size >= capacity && !entries.containsKey(key)) sweepFull(now)
        val room = entries.size < capacity || entries.containsKey(key)
        if (room) entries[key] = Entry(value, now)
        return room
    }

    private fun sweepFull(now: Long) {
        val previous = fullSweptAt.get()
        if (now - previous < maxOf(1L, ttl / FULL_SWEEPS_PER_TTL)) return
        if (!fullSweptAt.compareAndSet(previous, now)) return
        sweep(now, force = true)
    }

    private fun sweep(now: Long, force: Boolean = false) {
        val previous = sweptAt.get()
        if (!force && now - previous < ttl) return
        if (!sweptAt.compareAndSet(previous, now)) return
        entries.values.removeIf { now - it.at > ttl }
    }
}
