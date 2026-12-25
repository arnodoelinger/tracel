package com.tracel.platform.common.capture

import com.tracel.engine.common.io.orLog
import com.tracel.platform.common.util.runtime.Tried
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Runs writes in the order they were asked for: a visit must be opened before it is closed.
 */
public class ActorWrites(scope: CoroutineScope) {
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        // A stray cancellation from one write must not end the queue
        scope.launch {
            for (write in queue) runCatching { write() }.orLog(Tried.WRITE)
        }
    }

    /**
     * Submit a write to the actor.
     *
     * The write will be executed in the order it was submitted.
     */
    public fun submit(write: suspend () -> Unit) {
        queue.trySend(write)
    }
}
