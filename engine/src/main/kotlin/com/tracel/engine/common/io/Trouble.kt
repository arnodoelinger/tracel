package com.tracel.engine.common.io

import java.util.logging.Level

/**
 * The kinds of trouble `Tracel` can be in, each with a [label] its log lines begin with.
 */
public enum class Trouble(public val label: String, public val level: Level) {
    TRACEL_DIED("Fatal. Tracel died", Level.SEVERE), // Takes the server down

    STORAGE_FAILURE("Storage failure", Level.SEVERE),
    HISTORY_LOST("History lost", Level.SEVERE),
    EVENTS_LOST("Events lost", Level.SEVERE),
    CORE_FAILURE("Core failure", Level.SEVERE),
    ADDON_FAILURE("Addon failure", Level.SEVERE),
    ITEMS_LOST("Items lost", Level.WARNING),
    ITEMS_MISPLACED("Items misplaced", Level.WARNING),
    BLOCKS_LOST("Blocks lost", Level.WARNING),
    REFUSED("Refused", Level.WARNING),
}
