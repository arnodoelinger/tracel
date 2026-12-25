package com.tracel.platform.paper.bukkit.shadow.chunk;

import com.tracel.api.world.LookupArea;

import java.util.ArrayList;
import java.util.List;

/**
 * Chunk keys: both coordinates of a chunk in one number.
 */
public final class AreaChunks {
    private AreaChunks() { }

    public static long key(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }

    public static int xOf(long key) {
        return (int) (key >> 32);
    }

    public static int zOf(long key) {
        return (int) key;
    }

    /**
     * The chunks {@code area} covers, nearest its middle first and no more than {@code limit};
     * a whole world is none.
     */
    public static List<Long> of(LookupArea area, int limit) {
        ChunkArea covered = switch (area) {
            case LookupArea.Around it -> new ChunkArea(
                    it.getCenter().getX() - it.getRadius() >> 4,
                    it.getCenter().getZ() - it.getRadius() >> 4,
                    it.getCenter().getX() + it.getRadius() >> 4,
                    it.getCenter().getZ() + it.getRadius() >> 4
            );
            case LookupArea.Cube it ->
                    new ChunkArea(it.getMinX() >> 4, it.getMinZ() >> 4, it.getMaxX() >> 4, it.getMaxZ() >> 4);
            case LookupArea.Chunks it ->
                    ChunkArea.around(key(it.getCenter().getX() >> 4, it.getCenter().getZ() >> 4), it.getRadius());
            default -> null;
        };
        return covered == null ? List.of() : nearestFirst(covered, limit);
    }

    private static List<Long> nearestFirst(ChunkArea area, int limit) {
        int midX = (area.minX() + area.maxX()) / 2;
        int midZ = (area.minZ() + area.maxZ()) / 2;
        List<Long> found = new ArrayList<>();
        // Ring by ring around the middle
        for (int r = 0; r <= area.length() && found.size() < limit; r++) {
            for (int z = midZ - r; z <= midZ + r; z++) {
                int step = Math.abs(z - midZ) == r ? 1 : 2 * r; // Between the first and the last row, only the sides
                for (int x = midX - r; x <= midX + r && found.size() < limit; x += step) {
                    long key = key(x, z);
                    if (area.has(key)) found.add(key);
                }
            }
        }
        return found;
    }
}
