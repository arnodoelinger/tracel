package com.tracel.platform.common.util.runtime

import com.tracel.platform.common.monitoring.Telemetry
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger

/**
 * Logs a warning only once for each key.
 */
public object Warnings {
    private val said = ConcurrentHashMap.newKeySet<String>()

    /**
     * Logs a warning.
     */
    public fun once(logger: Logger, key: String, message: () -> String) {
        if (!said.add(key)) return
        Telemetry.warning(key)
        logger.warning(message())
    }
}
