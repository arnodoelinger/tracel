package com.tracel.platform.fabric.live

import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.state.BlockState
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Block states by how history writes them.
 */
internal object BlockStates {
    private val known = ConcurrentHashMap<String, Optional<BlockState>>()

    /**
     * The state [data] stands for, or `null` if this version of the game has none.
     */
    fun of(data: String): BlockState? = known.computeIfAbsent(data) {
        Optional.ofNullable(runCatching { BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, it, false).blockState() }.getOrNull())
    }.orElse(null)
}
