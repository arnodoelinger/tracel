package com.tracel.platform.paper.bukkit.shadow.chunk;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * A rectangle of chunks, both ends included.
 */
public record ChunkArea(int minX, int minZ, int maxX, int maxZ) {
    /**
     * The smallest one that has all of {@code chunks}, given by key.
     */
    public static ChunkArea around(Collection<Long> chunks) {
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (long key : chunks) {
            minX = Math.min(minX, AreaChunks.xOf(key));
            minZ = Math.min(minZ, AreaChunks.zOf(key));
            maxX = Math.max(maxX, AreaChunks.xOf(key));
            maxZ = Math.max(maxZ, AreaChunks.zOf(key));
        }
        return new ChunkArea(minX, minZ, maxX, maxZ);
    }

    public static ChunkArea around(long chunk, int radius) {
        int x = AreaChunks.xOf(chunk);
        int z = AreaChunks.zOf(chunk);
        return new ChunkArea(x - radius, z - radius, x + radius, z + radius);
    }

    public ChunkArea wider(int by) {
        return new ChunkArea(minX - by, minZ - by, maxX + by, maxZ + by);
    }

    /**
     * How many chunks its longer side takes.
     */
    public int length() {
        return Math.max(maxX - minX, maxZ - minZ) + 1;
    }

    public boolean has(long chunk) {
        int x = AreaChunks.xOf(chunk);
        int z = AreaChunks.zOf(chunk);
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    public List<Long> chunks() {
        List<Long> keys = new ArrayList<>((maxX - minX + 1) * (maxZ - minZ + 1));
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) keys.add(AreaChunks.key(x, z));
        return keys;
    }
}
