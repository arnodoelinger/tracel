package com.tracel.platform.common.capture.material

import com.tracel.engine.common.io.Trouble
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.report
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.rescue
import com.tracel.platform.common.capture.PendingCaptures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger

private val logger = Logger.getLogger("com.tracel.CommitQueue")

private const val MAX_COMMIT_BATCH = 256

/**
 * Storage writes the capture path owes, committed in batches off the event thread.
 *
 * Each one runs under its own mark: a write that fails is rolled back alone and
 * the rest of the batch stands.
 */
internal class CommitQueue(
    private val scope: CoroutineScope,
    private val unit: UnitOfWork,
    private val pending: PendingCaptures,
) {
    private class Commit(val what: Any, val ticket: Long, val work: suspend () -> Unit)

    private val commits = Channel<Commit>(Channel.UNLIMITED)
    private val committer = AtomicBoolean()

    /**
     * Queues [work] for the next batch. [what] names it in the log if it fails.
     */
    fun committing(what: Any, work: suspend () -> Unit) {
        val ticket = pending.owed()
        if (committer.compareAndSet(false, true)) startCommitter()
        if (commits.trySend(Commit(what, ticket, work)).isFailure) pending.done(ticket)
    }

    private fun startCommitter() {
        scope.launch {
            val batch = ArrayList<Commit>(MAX_COMMIT_BATCH)
            for (first in commits) {
                batch += first
                while (batch.size < MAX_COMMIT_BATCH) batch += commits.tryReceive().getOrNull() ?: break
                try {
                    commitAll(batch)
                } finally {
                    for (commit in batch) pending.done(commit.ticket)
                    batch.clear()
                }
            }
        }.invokeOnCompletion {
            while (true) pending.done(commits.tryReceive().getOrNull()?.ticket ?: break)
        }
    }

    private suspend fun commitAll(batch: List<Commit>) = rescue({ e ->
        logger.report(
            Trouble.EVENTS_LOST,
            "${batch.size} item changes were never recorded.",
            "Reason" to e.messageOrName(),
            failure = e,
        )
    }) {
        unit.atomically {
            for (commit in batch) {
                val mark = unit.mark()
                rescue({ e ->
                    unit.rollbackTo(mark)
                    val level = if (e is IllegalStateException) Level.FINE else Level.WARNING
                    logger.log(level, "Untracked material in ${commit.what}. Not recorded.", e)
                }) {
                    commit.work()
                    unit.release(mark)
                }
            }
        }
    }
}
