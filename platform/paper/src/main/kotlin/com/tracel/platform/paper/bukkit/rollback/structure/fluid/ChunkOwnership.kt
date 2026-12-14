package com.tracel.platform.paper.bukkit.rollback.structure.fluid

/**
 * A cache of chunk ownership for a world.
 *
 * This is used to avoid repeatedly checking whether a chunk is loaded
 * and owned by the server.
 */
internal fun interface ChunkOwnership {
    /**
     * @return whether the chunk at [x], [z] is loaded and owned by the server.
     */
    fun owns(x: Int, z: Int): Boolean
}
