package com.tracel.platform.common.util.whereabouts

import com.tracel.engine.model.holder.HolderId
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * Last chunk a tracked entity was seen in.
 */
public class EntityWhereabouts(private val capacity: Int = UNBOUNDED) {
    private val at = ConcurrentHashMap<UUID, HolderId.Block>()
    private val order = if (capacity > 0) ConcurrentLinkedQueue<UUID>() else null
    private val queued = AtomicInteger()
    private val last = ConcurrentHashMap<UUID, HolderId.Block>()

    companion {
        private const val UNBOUNDED = 0
        private const val LAST_KEPT = 50_000
    }

    /**
     * Remember an entity's position.
     */
    public fun remember(uuid: UUID, pos: HolderId.Block) {
        val known = at.put(uuid, pos) != null
        val order = order ?: return
        if (known) return
        order += uuid
        queued.incrementAndGet()
        while (at.size > capacity || queued.get() > capacity * 2) {
            val oldest = order.poll() ?: break
            queued.decrementAndGet()
            at.remove(oldest)
        }
    }

    /**
     * Stop tracking an entity; where it stood is still on hand through [lastKnown].
     */
    public fun forget(uuid: UUID) {
        val was = at.remove(uuid) ?: return
        if (last.size >= LAST_KEPT) last.clear()
        last[uuid] = was
    }

    /**
     * @return the entity's last known position.
     */
    public fun at(uuid: UUID): HolderId.Block? = at[uuid]

    /**
     * @return where the entity stood, gone or not: what a vanished hull was owed lands there.
     */
    public fun lastKnown(uuid: UUID): HolderId.Block? = at[uuid] ?: last[uuid]
}
