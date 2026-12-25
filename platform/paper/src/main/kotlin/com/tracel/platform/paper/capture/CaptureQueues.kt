package com.tracel.platform.paper.capture

import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.ledger.ItemForms
import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import com.tracel.platform.paper.bukkit.item.PendingItemForms
import com.tracel.platform.paper.listener.support.drop.BlockReleaseQueue
import com.tracel.platform.paper.listener.support.entity.LiveProjectile
import com.tracel.platform.paper.listener.support.lectern.LecternPages
import kotlinx.coroutines.*

private const val LAST_WAIT_MILLIS = 500L
private const val NOTES_EVERY_MILLIS = 5_000L

/**
 * The queues between an event and the storage: they start together, are flushed one after the other,
 * and write the last of what they hold before they stop.
 *
 * [drain] empties the capture ring, and says whether it got through; [startDrain] keeps doing so.
 * [watch] is told of every loop, for the case that it dies.
 */
internal class CaptureQueues(
    private val scope: CoroutineScope,
    private val pending: PendingCaptures,
    private val entities: EntityCaptureQueue,
    private val releases: BlockReleaseQueue,
    private val itemForms: ItemForms,
    private val ground: GroundWhereabouts,
    private val drain: suspend () -> Boolean,
    private val startDrain: (CoroutineScope) -> Job,
    private val watch: (loop: Job, name: String) -> Unit,
) : Part {
    private var loops = emptyList<Job>()

    override fun start() {
        PendingItemForms.reset()
        loops = listOf(
            startDrain(scope).also { watch(it, "capture drain") },
            entities.start(scope).also { watch(it, "entity drain") },
            scope.launch { keepNotes() }.also { watch(it, "item-form drain") },
            releases.start(scope).also { watch(it, "release drain") },
        )
    }

    /**
     * [flush] for a shutdown, which waits for nobody longer than it has to.
     */
    override suspend fun stop() = try {
        pending.await(LAST_WAIT_MILLIS)
        releases.flush()
        val _ = drain()
        entities.flush(LAST_WAIT_MILLIS)
        writeNotes()
    } finally {
        loops.forEach(Job::cancel)
    }

    /**
     * Everything captured before this call; `false` if some of it did not make it in time.
     */
    suspend fun flush(): Boolean = coroutineScope {
        val seen = async { entities.flush() }
        val first = pending.await()
        releases.flush()
        val drained = drain()
        val second = pending.await()
        val settled = seen.await() && entities.flush()
        writeNotes()
        first && second && settled && drained
    }

    private suspend fun keepNotes() {
        try {
            while (true) {
                writeNotes()
                PendingItemForms.awaitWork(NOTES_EVERY_MILLIS)
            }
        } finally {
            withContext(NonCancellable) { writeNotes() }
        }
    }

    private suspend fun writeNotes() {
        writeItemForms()
        ground.flush()
        LecternPages.flush()
        LiveProjectile.flush()
    }

    private suspend fun writeItemForms() {
        val batch = PendingItemForms.drain()
        if (batch.isEmpty()) return
        try {
            itemForms.putAll(batch)
        } catch (failure: Throwable) {
            PendingItemForms.requeue(batch)
            throw failure
        }
    }
}
