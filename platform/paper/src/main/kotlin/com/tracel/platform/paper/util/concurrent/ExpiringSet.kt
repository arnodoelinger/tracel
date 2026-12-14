package com.tracel.platform.paper.util.concurrent

/**
 * A set of keys that expire after [ttl], on the same clock as [ExpiringMap].
 *
 * It's useful for short-lived de-duplication where only key presence matters.
 */
internal class ExpiringSet<K : Any>(
    ttl: Long,
    capacity: Int = Int.MAX_VALUE,
    clock: () -> Long = System::currentTimeMillis,
) {
    private val entries = ExpiringMap<K, Unit>(ttl, capacity, clock)

    /**
     * Adds [key] if absent.
     */
    fun add(key: K): Boolean = entries.putIfAbsent(key, Unit)

    /**
     * Adds [key], or makes it fresh again when it is there.
     */
    fun mark(key: K) {
        entries.put(key, Unit)
    }

    /**
     * @return whether [key] was present and non-expired.
     */
    fun remove(key: K): Boolean = entries.remove(key) != null

    /**
     * @return whether [key] is present and non-expired.
     */
    operator fun contains(key: K): Boolean = key in entries
}
