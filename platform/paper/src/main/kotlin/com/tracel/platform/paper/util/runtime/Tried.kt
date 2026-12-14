package com.tracel.platform.paper.util.runtime

import com.tracel.platform.common.failure.Chore
import java.util.logging.Level

/**
 * What the plugin asks of `Bukkit` and can live without.
 *
 * [Level.WARNING] risks items or files.
 */
internal enum class Tried(override val what: String, override val level: Level = Level.FINE) : Chore {
    LOOKS("restore how an entity looks"),
    ITEMS("move items", Level.WARNING),
    ENTITY("remove or mark an entity", Level.WARNING),
    BLOCK("update a block", Level.WARNING),
    VIEW("update what players see"),
    CHUNK("load or release a chunk"),
    FILE("touch a plugin file", Level.WARNING),
    SCHEDULE("schedule a task", Level.WARNING),
    SERVER("use a server feature"),
    HOOK("talk to another plugin"),
    WRITE("run a queued write", Level.WARNING),
}
