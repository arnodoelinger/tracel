package com.tracel.platform.common.lifecycle

import com.tracel.platform.common.failure.Then
import com.tracel.platform.common.failure.failed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.logging.Logger

/**
 * Starts [parts] in order and stops them in reverse.
 */
public class Lifecycle(private val logger: Logger, private vararg val parts: Part) {
    /**
     * Starts the parts.
     */
    public fun start(): Unit = parts.forEach(Part::start)

    /**
     * Stops every part, even when one before it failed to.
     *
     * Out of time, the rest still get to do what they need not wait for.
     */
    public suspend fun stop() {
        for (part in parts.reversed()) {
            try {
                part.stop()
            } catch (_: CancellationException) {
                continue
            } catch (failure: Throwable) {
                logger.failed("Could not shut down ${part.javaClass.simpleName} cleanly", failure, Then.SHUTDOWN_GOES_ON)
            }
        }
        currentCoroutineContext().ensureActive()
    }
}
