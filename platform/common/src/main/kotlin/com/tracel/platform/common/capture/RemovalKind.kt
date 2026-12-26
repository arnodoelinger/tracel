package com.tracel.platform.common.capture

/**
 * What becomes of a removal in the world log.
 */
public enum class RemovalKind {
    IGNORE,
    SCENERY_ONLY,
    BLAMED_ONLY,
    RECORD,

    ;

    /**
     * @return whether this kind of removal is a world-log row.
     */
    public fun records(scenery: Boolean, blamed: Boolean): Boolean = when (this) {
        IGNORE -> false
        SCENERY_ONLY -> scenery
        BLAMED_ONLY -> blamed
        RECORD -> true
    }
}
