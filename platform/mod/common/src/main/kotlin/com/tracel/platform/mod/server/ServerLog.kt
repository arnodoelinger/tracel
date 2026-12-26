package com.tracel.platform.mod.server

import com.tracel.platform.game.item.level
import org.slf4j.LoggerFactory
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * Everything `Tracel` logs. The parts below log to children of it.
 */
internal val LOG: Logger = Logger.getLogger("com.tracel").apply {
    useParentHandlers = false
    addHandler(ServerLog)
}

// Without it nothing we log would make it to the log of the server
private object ServerLog : Handler() {
    private val server = LoggerFactory.getLogger("Tracel")

    override fun publish(record: LogRecord) {
        when {
            record.level.intValue() >= Level.SEVERE.intValue() -> server.error(record.message, record.thrown)
            record.level.intValue() >= Level.WARNING.intValue() -> server.warn(record.message, record.thrown)
            record.level.intValue() >= Level.INFO.intValue() -> server.info(record.message, record.thrown)
            else -> server.debug(record.message, record.thrown)
        }
    }

    override fun flush() = Unit

    override fun close() = Unit
}
