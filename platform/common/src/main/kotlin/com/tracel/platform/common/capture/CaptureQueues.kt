package com.tracel.platform.common.capture

import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.ledger.ItemForms
import com.tracel.platform.common.capture.material.LecternPages
import com.tracel.platform.common.capture.material.LiveProjectile
import com.tracel.platform.common.capture.material.PendingItemForms
import com.tracel.platform.common.capture.material.drop.BlockReleaseQueue
import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import kotlinx.coroutines.*

private const val LAST_WAIT_MILLIS = 500L
private const val NOTES_EVERY_MILLIS = 5_000L

/**
 * The queues between an event and the storage: they start together,
 * are flushed one after the other, and write the last of what they hold before they stop.
 *
 * [drain] empties the capture ring, and says whether it got through; [startDrain] keeps doing so.
 * [watch] is told of every loop, for the case that it dies.
 */
public class CaptureQueues(
    private val scope: CoroutineScope,
    private val pending: PendingCaptures,
    private val entities: EntityCaptureQueue,
    private val releases: BlockReleaseQueue,
    private val itemForms: ItemForms,
    private val ground: GroundWhereabouts,
    private val actors: ActorLog,
    private val drain: suspend () -> Boolean,
    private val startDrain: (CoroutineScope) -> Job,
    private val watch: (loop: Job, name: String) -> Unit,
) : Part, CaptureBacklog {
    private var loops = emptyList<Job>()

    override val owed: Int get() = pending.owedNow()

    override fun start() {
        PendingItemForms.reset()
        loops = listOf(
            startDrain(scope).also { watch(it, "capture drain") },
            entities.start(scope).also { watch(it, "entity drain") },
            scope.launch { keepNotes() }.also { watch(it, "item-form drain") },
            releases.start(scope).also { watch(it, "release drain") },
        )
    }

    override suspend fun stop(): Unit = try {
        val _ = pending.await(LAST_WAIT_MILLIS)
        releases.flush()
        val _ = drain()
        val _ = entities.flush(LAST_WAIT_MILLIS)
        writeNotes(all = true)
    } finally {
        loops.forEach(Job::cancel)
    }

    override suspend fun await(timeoutMillis: Long): Boolean = pending.await(timeoutMillis)

    override fun forgetAll() {
        LecternPages.forgetAll()
        LiveProjectile.forgetAll()
    }

    override suspend fun flush(): Boolean = coroutineScope {
        val seen = async { entities.flush() }
        val first = pending.await()
        releases.flush()
        val drained = drain()
        val second = pending.await()
        val settled = seen.await() && entities.flush()
        writeNotes(all = true)
        first && second && settled && drained
    }

    private suspend fun keepNotes() {
        try {
            while (true) {
                writeNotes()
                PendingItemForms.awaitWork(NOTES_EVERY_MILLIS)
            }
        } finally {
            withContext(NonCancellable) { writeNotes(all = true) }
        }
    }

    private suspend fun writeNotes(all: Boolean = false) {
        writeItemForms()
        ground.flush()
        LecternPages.flush()
        LiveProjectile.flush()
        actors.flush(all)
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
