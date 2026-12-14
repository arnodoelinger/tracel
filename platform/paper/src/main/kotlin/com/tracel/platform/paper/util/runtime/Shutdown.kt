package com.tracel.platform.paper.util.runtime

import com.tracel.platform.common.failure.Then
import com.tracel.platform.common.failure.failed
import java.util.logging.Logger

/**
 * Runs [step] without preventing later shutdown steps from running.
 */
internal inline fun stopping(logger: Logger, what: String, step: () -> Unit) {
    try {
        step()
    } catch (failure: Throwable) {
        logger.failed("Could not shut down $what cleanly", failure, Then.SHUTDOWN_GOES_ON)
    }
}
