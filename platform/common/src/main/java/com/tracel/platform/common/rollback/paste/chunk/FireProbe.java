package com.tracel.platform.common.rollback.paste.chunk;

import com.tracel.platform.common.rollback.block.BlockTrait;
import com.tracel.platform.common.rollback.paste.Fuse;
import com.tracel.platform.common.rollback.paste.StateTraits;
import com.tracel.platform.common.rollback.paste.bridge.ChunkHandles;

import java.util.IdentityHashMap;
import java.util.function.Predicate;

/**
 * Answers "certainly no fire here" from the section palette,
 * without reading a single block.
 */
public final class FireProbe {
    private final Fuse fuse;
    private final ChunkCache chunks;
    private final IdentityHashMap<Object, Boolean> free = new IdentityHashMap<>();
    private final Predicate<Object> fire;

    public FireProbe(Fuse fuse, ChunkCache chunks, StateTraits traits) {
        this.fuse = fuse;
        this.chunks = chunks;
        this.fire = state -> traits.kinds(state).contains(BlockTrait.FIRE);
    }

    /**
     * Whether the section holding the block certainly has no fire in it.
     */
    public boolean freeAt(int x, int y, int z) {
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
     * Sections are not the same objects after a chunk comes back.
     */
    public void reset() {
        free.clear();
    }
}
