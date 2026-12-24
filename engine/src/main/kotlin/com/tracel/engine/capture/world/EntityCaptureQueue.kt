package com.tracel.engine.capture.world

import com.tracel.model.world.entity.EntityChange
import com.tracel.platform.common.failure.attempt
import com.tracel.platform.common.io.reason
import com.tracel.platform.common.storage.UnitOfWork
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds

/**
 * Entity changes on their way to the storage, many to a commit.
 */
public class EntityCaptureQueue(
    private val recorder: WorldRecorder,
    private val unit: UnitOfWork,
    private val waits: (Throwable) -> Boolean = { false },
) {
    private val queue = Channel<EntityChange>(CAPACITY)
    private val accepted = atomic(0L)
    private val settled = atomic(0L)
    private val overflowCount = atomic(0L)
    private val failedCount = atomic(0L)
    public val overflowed: Long get() = overflowCount.value
    public val dropped: Long get() = overflowCount.value + failedCount.value

    /**
     * Hands [change] to the writer.
     *
     * @return `false` if the queue was full and it was dropped.
     */
    public fun offer(change: EntityChange): Boolean {
        accepted.incrementAndGet()
        if (queue.trySend(change).isSuccess) return true

        accepted.decrementAndGet()
        val total = overflowCount.incrementAndGet()
        if (total == 1L || total % OVERFLOW_REPORT_EVERY == 0L) {
            logger.warning("Entity capture queue is full: $total entity changes lost so far. They cannot be rolled back.")
        }
        return false
    }

    /**
     * Waits until everything accepted before the call has been written or given up on.
     * What arrives meanwhile is not waited for: a busy server is never quiet.
     *
     * @return `false` if time ran out, and the log still misses the last few changes.
     */
    public suspend fun flush(timeoutMs: Long = 2_000): Boolean {
        val upTo = accepted.value
        val deadline = System.currentTimeMillis() + timeoutMs
        while (settled.value < upTo && System.currentTimeMillis() < deadline) {
            delay(1.milliseconds)
        }
        return settled.value >= upTo
    }

    /**
     * Writes whatever has piled up, a batch at a time, until [scope] is canceled.
     */
    public fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            val batch = nextBatch()
            try {
                write(batch)
            } finally {
                settled.addAndGet(batch.size.toLong())
            }
        }
    }

    private suspend fun nextBatch(): List<EntityChange> {
        val batch = arrayListOf(queue.receive())
        while (batch.size < MAX_BATCH) batch += queue.tryReceive().getOrNull() ?: break
        return batch
    }

    private suspend fun write(batch: List<EntityChange>) {
        var failure = commit(batch)
        while (failure != null && waits(failure)) {
            delay(RETRY_MILLIS.milliseconds)
            failure = commit(batch)
        }
        if (failure == null) return
        if (batch.size == 1) return lost(batch.single(), failure)
        for (change in batch) write(listOf(change))
    }

    private suspend fun commit(batch: List<EntityChange>): Throwable? =
        attempt { unit.atomically { for (change in batch) recorder.record(change) } }.exceptionOrNull()

    private fun lost(change: EntityChange, failure: Throwable) {
        failedCount.incrementAndGet()
        logger.warning(
            "Could not record ${change.action} of entity ${change.entity} at ${change.at} (${failure.reason()}). " +
                    "$dropped entity changes lost so far."
        )
    }

    companion {
        private val logger: Logger = Logger.getLogger("EntityCaptureQueue")

        private const val CAPACITY = 1 shl 14
        private const val MAX_BATCH = 512
        private const val OVERFLOW_REPORT_EVERY = 1_000L
        private const val RETRY_MILLIS = 1_000L
    }
}
