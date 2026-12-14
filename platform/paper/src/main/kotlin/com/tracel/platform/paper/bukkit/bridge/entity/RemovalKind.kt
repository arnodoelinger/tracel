package com.tracel.platform.paper.bukkit.bridge.entity

/**
 * @return whether this removal is a world-log row.
 */
enum class RemovalKind {
    IGNORE,
    SCENERY_ONLY,
    BLAMED_ONLY,
    RECORD;

    /**
     * @return whether this kind of removal is a world-log row.
     */
    fun records(scenery: Boolean, blamed: Boolean): Boolean = when (this) {
        IGNORE -> false
        SCENERY_ONLY -> scenery
        BLAMED_ONLY -> blamed
        RECORD -> true
    }
}
