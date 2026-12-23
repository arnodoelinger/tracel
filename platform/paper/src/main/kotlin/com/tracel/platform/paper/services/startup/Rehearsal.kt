package com.tracel.platform.paper.services.startup

import com.tracel.platform.common.failure.attempt
import com.tracel.platform.paper.services.TracelServices
import kotlinx.coroutines.delay
import java.util.logging.Level
import kotlin.time.Duration.Companion.seconds

private val LASTS = 6.seconds
private val LOOKS_EVERY = 10.seconds

/**
 * Once a start, as soon as there is some history to practice on.
 */
internal suspend fun TracelServices.rehearseRollbacks() {
    while (true) {
        delay(LOOKS_EVERY)
        if (restoring.composite.isRunning) continue
        val done = attempt { restoring.composite.rehearse(LASTS) }.getOrElse { failure ->
            plugin.logger.log(Level.FINE, "Could not warm rollbacks up.", failure)
            return
        }
        if (done) return
    }
}
