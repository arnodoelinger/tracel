package com.tracel.engine.model.world

/**
 * Block's coordinates.
 */
@JvmExposeBoxed
public data class BlockPos(
    public val world: WorldId,
    public val x: Int,
    public val y: Int,
    public val z: Int,
)

public const val TILE_SHIFT: Int = 4
