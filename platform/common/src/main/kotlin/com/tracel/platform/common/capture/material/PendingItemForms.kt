package com.tracel.platform.common.capture.material

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.tracel.engine.model.item.ContentHash
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.material.PendingItemForms.seen
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds

/**
 * Decorated stacks seen on a region thread, waiting for the storage thread.
 *
 * Region thread cannot touch the store. The same enchanted sword shows up thousands
 * of times; [seen] writes it once. [com.tracel.platform.common.capture.CaptureQueues]
 * drains this later.
 *
 * Dropping an entry loses fidelity. Missing bytes restore as a plain stack of the
 * right material — which is what every decorated item used to do anyway.
 */
public object PendingItemForms {
    private val seen: Cache<String, Boolean> = Caffeine.newBuilder().maximumSize(65_536).build()
    private val pending = ConcurrentLinkedQueue<Pair<ContentHash, ByteArray>>()
    private val woken = Channel<Unit>(Channel.CONFLATED)
    private val keys = CopyOnWriteArrayList<Cache<*, *>>()

    /**
     * Keys of stacks already looked at. Forgotten together with the forms: a key from here
     * has written its form.
     */
    public fun <S : Any> keysOf(): Cache<S, ItemKey> =
        Caffeine.newBuilder().maximumSize(16_384).build<S, ItemKey>().also { keys += it }

    /**
     * Remember a decorated stack, waiting for the storage thread.
     */
    public fun remember(hash: ContentHash, bytes: ByteArray) {
        // A full memory forgets the rarest, never refuses: a write twice costs nothing,
        // a form never written is a plain restore.
        if (seen.asMap().putIfAbsent(hash.hex, true) != null) return
        pending += hash to bytes
        val _ = woken.trySend(Unit)
    }

    /**
     * Sleep until there is a batch, or [timeoutMillis] runs out.
     */
    public suspend fun awaitWork(timeoutMillis: Long) {
        val _ = withTimeoutOrNull(timeoutMillis.milliseconds) { woken.receive() }
    }

    /**
     * Find a decorated stack or return a plain stack of the right material.
     */
    public fun find(hash: ContentHash): ByteArray? {
        for ([queued, bytes] in pending) if (queued == hash) return bytes
        return null
    }

    /**
     * Put a failed write back.
     *
     * [seen] means "already handled". Drain, hand to storage, throw — queue empty,
     * hash still marked seen; those bytes never come back for the life of the
     * process.
     *
     * The next restore of that map is a blank page.
     */
    public fun requeue(forms: Map<ContentHash, ByteArray>) {
        for ([hash, bytes] in forms) pending += hash to bytes
    }

    /**
     * Drain the pending queue, returning a map of hashes to bytes.
     */
    public fun drain(): Map<ContentHash, ByteArray> {
        if (pending.isEmpty()) return emptyMap()
        val out = HashMap<ContentHash, ByteArray>()
        while (true) {
            val [hash, bytes] = pending.poll() ?: break
            out[hash] = bytes
        }
        return out
    }

    /**
     * After a purge, write everything again.
     */
    public fun reset() {
        seen.invalidateAll()
        pending.clear()
        keys.forEach(Cache<*, *>::invalidateAll)
    }
}
