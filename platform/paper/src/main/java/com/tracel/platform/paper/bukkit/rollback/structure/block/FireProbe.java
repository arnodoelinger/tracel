package com.tracel.platform.paper.bukkit.rollback.structure.block;

import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.ChunkHandles;
import org.bukkit.Material;

import java.util.IdentityHashMap;
import java.util.function.Predicate;

/**
 * Answers "certainly no fire here" from the section palette,
 * without reading a single block.
 */
final class FireProbe {
    private final Fuse fuse;
    private final ChunkCache chunks;
    private final IdentityHashMap<Object, Boolean> free = new IdentityHashMap<>();
    private final Predicate<Object> fire;

    private int lastCx = Integer.MIN_VALUE;
    private int lastCz = Integer.MIN_VALUE;
    private int lastSection = Integer.MIN_VALUE;

    private boolean lastTop;
    private boolean lastFreeAround;

    FireProbe(Fuse fuse, ChunkCache chunks, StateTraits traits) {
        this.fuse = fuse;
        this.chunks = chunks;
        this.fire = state -> {
            Material material = traits.material(state);
            return material == Material.FIRE || material == Material.SOUL_FIRE;
        };
    }

    /**
     * Whether the section holding the block certainly has no fire in it.
     */
    boolean freeAt(int x, int y, int z) {
        if (fuse.dead || ChunkHandles.MAYBE_HAS == null) return false;
        try {
            PasteChunk chunk = chunks.get(x >> 4, z >> 4);
            if (chunk == null) return false;

            Object section = chunk.section(y);
            if (section == null) return false;

            Boolean known = free.get(section);
            if (known != null) return known;

            boolean clear = !(boolean) ChunkHandles.MAYBE_HAS.invokeExact(section, (Object) fire);
            free.put(section, clear);
            return clear;
        } catch (Throwable failure) {
            return false;
        }
    }

    /**
     * {@link #freeAt} for the block and the one above it, cached across consecutive blocks
     * in the same section.
     */
    boolean freeAround(int x, int y, int z) {
        int cx = x >> 4;
        int cz = z >> 4;
        int sec = y >> 4;
        boolean top = (y & 15) == 15;

        if (cx == lastCx && cz == lastCz && sec == lastSection && top == lastTop) {
            return lastFreeAround;
        }

        boolean result = freeAt(x, y, z) && freeAt(x, y + 1, z);
        lastCx = cx;
        lastCz = cz;
        lastSection = sec;
        lastTop = top;
        lastFreeAround = result;
        return result;
    }

    /**
     * Sections are not the same objects after a chunk comes back.
     */
    void reset() {
        free.clear();
        lastCx = Integer.MIN_VALUE;
        lastCz = Integer.MIN_VALUE;
        lastSection = Integer.MIN_VALUE;
    }
}
