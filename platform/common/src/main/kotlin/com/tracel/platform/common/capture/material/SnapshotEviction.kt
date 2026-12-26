package com.tracel.platform.common.capture.material

import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.PendingCaptures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Forgets what those who are gone had, once everything about them is written.
 */
public class SnapshotEviction(
    private val scope: CoroutineScope,
    private val differ: SnapshotDiffer,
    private val pending: PendingCaptures,
) {
    private val queued = ConcurrentLinkedQueue<HolderId>()
    private val draining = AtomicBoolean()

    /**
     * [holders] left the world with their player or their chunk.
     */
    public fun left(holders: List<HolderId>) {
        queued += holders
        if (queued.isEmpty() || !draining.compareAndSet(false, true)) return
        val _ = scope.launch {
            try {
                while (queued.isNotEmpty()) {
                    val batch = ArrayList<HolderId>()
                    while (true) batch += queued.poll() ?: break
                    val _ = pending.await()
                    for (holder in batch) differ.forget(holder)
                }
            } finally {
                draining.set(false)
                if (queued.isNotEmpty()) left(emptyList())
            }
        }
    }
}
