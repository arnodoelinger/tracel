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
 * Batches entity changes into one commit.
 */
public class EntityCaptureQueue(
    private val recorder: WorldRecorder,
    private val unit: UnitOfWork,
    capacity: Int = DEFAULT_CAPACITY,
    private val maxBatch: Int = DEFAULT_MAX_BATCH,
    private val waits: (Throwable) -> Boolean = { false },
) {
    private val queue = Channel<EntityChange>(capacity)
    private val droppedCount = atomic(0L)
    private val overflowCount = atomic(0L)
    private val offered = atomic(0L)
    private val settled = atomic(0L)

    public val dropped: Long get() = droppedCount.value
    public val overflowed: Long get() = overflowCount.value

    /**
     * Hands [change] to the writer.
     *
     * @return `false` if the queue was full and it was dropped.
     */
    public fun offer(change: EntityChange): Boolean {
        offered.incrementAndGet()
        if (queue.trySend(change).isSuccess) return true
        settled.incrementAndGet()
        overflowCount.incrementAndGet()
        val total = droppedCount.incrementAndGet()
        if (total == 1L || total % DROP_REPORT_EVERY == 0L) {
            logger.warning(
                "Entity capture queue is full: $total entity changes lost so far. They cannot be rolled back."
            )
        }
        return false
    }

    /**
     * Waits until everything [offer] accepted before the call has been written (or dropped by the
     * writer). What arrives meanwhile is not waited for: a busy server is never quiet.
     *
     * @return whether it all landed. False means whoever reads the log next is reading a window
     * that does not yet have the last few entity changes in it.
     */
    public suspend fun flush(timeoutMs: Long = 2_000): Boolean {
        val upTo = offered.value
        val deadline = System.currentTimeMillis() + timeoutMs
        while (settled.value < upTo && System.currentTimeMillis() < deadline) {
            delay(1.milliseconds)
        }
        return settled.value >= upTo
    }

    /**
     * Runs until [scope] is canceled, writing whatever has piled up as one unit of work at a time.
     */
    public fun start(scope: CoroutineScope): Job = scope.launch {
        val batch = ArrayList<EntityChange>(maxBatch)
        while (isActive) {
            batch += queue.receive()
            while (batch.size < maxBatch) {
                val next = queue.tryReceive().getOrNull() ?: break
                batch += next
            }
            try {
                writeBatch(batch)
            } finally {
                settled.addAndGet(batch.size.toLong())
            }
            batch.clear()
        }
    }

    private suspend fun writeBatch(batch: List<EntityChange>) {
        while (true) {
            val failure = attempt {
                unit.atomically { for (i in batch.indices) recorder.recordEntity(batch[i]) }
            }.exceptionOrNull() ?: return
            if (!waits(failure)) return writeOneByOne(batch)
            delay(WAIT_RETRY_MILLIS.milliseconds)
        }
    }

    private suspend fun writeOneByOne(batch: List<EntityChange>) {
        for (change in batch) {
            attempt { unit.atomically { recorder.recordEntity(change) } }.onFailure { failure ->
                val total = droppedCount.incrementAndGet()
                logger.warning(
                    "Could not record ${change.action} of entity ${change.entity} at ${change.at} (${failure.reason()}). " +
                            "$total entity changes lost so far."
                )
            }
        }
    }

    companion {
        private val logger: Logger = Logger.getLogger("EntityCaptureQueue")

        private const val DEFAULT_CAPACITY = 1 shl 14
        private const val DEFAULT_MAX_BATCH = 512
        private const val DROP_REPORT_EVERY = 1_000L
        private const val WAIT_RETRY_MILLIS = 1_000L
    }
}
