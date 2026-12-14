package com.tracel.platform.paper.bukkit.server

import com.tracel.api.Unstable

/**
 * The heightmaps a chunk keeps, named as the server's own `Heightmap.Types` constants.
 */
@Unstable
internal enum class HeightmapType {
    MOTION_BLOCKING,
    MOTION_BLOCKING_NO_LEAVES,
    OCEAN_FLOOR,
    WORLD_SURFACE,
}
