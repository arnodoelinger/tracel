package com.tracel.platform.common.failure

import java.util.logging.Level
import java.util.logging.Logger

/**
 * What happens after a failure, the tail of its log line.
 */
public enum class Then(public val text: String) {
    NOT_RECORDED("Not recorded."),
    RETRYING("Retrying."),
    SKIPPED("Skipped."),
    SHUTDOWN_GOES_ON("Shutdown goes on."),
}

/**
 * "[what] (why). [then]", with the stack trace.
 */
public fun Logger.failed(what: String, failure: Throwable, then: Then? = null, level: Level = Level.WARNING) {
    val tail = then?.let { " ${it.text}" }.orEmpty()
    log(level, "$what (${failure.messageOrName()}).$tail", failure)
}
