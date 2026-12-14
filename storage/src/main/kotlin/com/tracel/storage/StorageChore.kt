package com.tracel.storage

import com.tracel.platform.common.failure.Chore
import java.util.logging.Level

/**
 * Housekeeping the next pass repeats anyway.
 */
internal enum class StorageChore(override val what: String, override val level: Level = Level.FINE) : Chore {
    COMPACTION("schedule compaction"),
    FLUSH("schedule a flush"),
    SWEEP("sweep stale segment files", Level.WARNING),
    RETIRE("delete a retired segment"),
}
