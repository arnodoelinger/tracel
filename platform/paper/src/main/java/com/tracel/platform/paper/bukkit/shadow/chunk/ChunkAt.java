package com.tracel.platform.paper.bukkit.shadow.chunk;

/**
 * What there is for the chunk at {@code x}, {@code z}, {@code null} for nothing.
 */
@FunctionalInterface
public interface ChunkAt {
    Object at(int x, int z);
}
