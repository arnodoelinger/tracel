package com.tracel.platform.game

import net.minecraft.world.level.block.state.BlockState
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Block states by how history writes them.
 */
public object BlockStates {
    private val known = ConcurrentHashMap<String, Optional<BlockState>>()

    /**
     * The state [data] stands for, or `null` if this version of the game has none.
     */
    public fun of(data: String): BlockState? = known.computeIfAbsent(data) {
        Optional.ofNullable(runCatching { blockState(it) }.getOrNull())
    }.orElse(null)
}
