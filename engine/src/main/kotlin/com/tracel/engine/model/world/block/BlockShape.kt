package com.tracel.engine.model.world.block

/**
 * What a block looks like.
 */
@JvmExposeBoxed
public data class BlockShape(
    public val data: BlockDataKey,
    public val extras: BlockExtras? = null,
)
