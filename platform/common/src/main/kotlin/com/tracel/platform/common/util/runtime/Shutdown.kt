package com.tracel.platform.common.util.runtime

import com.tracel.engine.common.io.Then
import com.tracel.engine.common.io.failed
import java.util.logging.Logger

/**
 * Runs [step] without preventing later shutdown steps from running.
 */
public inline fun stopping(logger: Logger, what: String, step: () -> Unit) {
    try {
        step()
    } catch (failure: Throwable) {
        logger.failed("Could not shut down $what cleanly", failure, Then.SHUTDOWN_GOES_ON)
    }
}
