package com.tracel.engine.rollback.structure

import com.tracel.platform.failure.Chore
import java.util.logging.Level

internal enum class StructureChore(override val what: String, override val level: Level) : Chore {
    RELEASE_HOLD("release a hold", Level.WARNING),
}
