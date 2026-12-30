package com.tracel.platform.common.server.classes

import com.tracel.annotations.Unstable

/**
 * The heightmaps a chunk keeps, named as the server's own `Heightmap.Types` constants.
 */
@Unstable
public enum class HeightmapType {
    MOTION_BLOCKING,
    MOTION_BLOCKING_NO_LEAVES,
    OCEAN_FLOOR,
    WORLD_SURFACE,
}
