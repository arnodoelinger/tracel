package com.tracel.platform.game.server

import org.slf4j.LoggerFactory
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

private const val ROOT = "com.tracel"

/**
 * Takes everything `Tracel` logs to the log of the server, each class as `Tracel/ClassName`.
 */
public object ServerLog : Handler() {
    private val log = Logger.getLogger(ROOT) // Held

    /**
     * Starts taking it.
     *
     * Again after a restart of `Tracel` replaces the one before.
     */
    public fun open() {
        log.useParentHandlers = false
        log.handlers.forEach(log::removeHandler)
        log.addHandler(this)
    }

    override fun publish(record: LogRecord) {
        val name = record.loggerName
        val part = if (name == null || name == ROOT) "" else "/" + name.substringAfterLast('.').substringBefore('$')
        val server = LoggerFactory.getLogger("Tracel$part")
        val level = record.level.intValue()
        when {
            level >= Level.SEVERE.intValue() -> server.error(record.message, record.thrown)
            level >= Level.WARNING.intValue() -> server.warn(record.message, record.thrown)
            level >= Level.INFO.intValue() -> server.info(record.message, record.thrown)
            else -> server.debug(record.message, record.thrown)
        }
    }

    override fun flush(): Unit = Unit

    override fun close(): Unit = Unit
}
