package com.tracel.engine.common.io

import java.util.logging.Level
import java.util.logging.Logger

/**
 * Something allowed to fail: what was tried, and how much it hurts when it did not work.
 */
public interface Chore {
    public val what: String
    public val level: Level
}

/**
 * The end of a `runCatching` nobody needs the value of.
 *
 * In a coroutine start it with [attempt].
 */
public fun Result<*>.orLog(chore: Chore, subject: Any? = null) {
    onFailure {
        val at = subject?.let { of -> " ($of)" }.orEmpty()
        val log = Logger.getLogger(chore.javaClass.name)
        log.log(chore.level, "Could not ${chore.what}$at: ${it.messageOrName()}.", it)
    }
}
