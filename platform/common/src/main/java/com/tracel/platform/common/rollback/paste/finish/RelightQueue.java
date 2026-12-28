package com.tracel.platform.common.rollback.paste.finish;

import com.tracel.engine.model.rollback.PackedBlocks;
import com.tracel.platform.common.rollback.paste.PasteWorld;
import com.tracel.platform.common.rollback.paste.StateTraits;
import com.tracel.platform.common.rollback.paste.bridge.ChunkHandles;
import com.tracel.platform.common.rollback.paste.bridge.LightHandles;
import com.tracel.platform.common.rollback.paste.chunk.LongMap;
import com.tracel.platform.common.rollback.paste.chunk.PasteChunk;
import com.tracel.platform.common.rollback.paste.chunk.SectionDraft;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Chunks whose light a paste may have changed, relit in one call at the end.
 *
 * <p>A write near a chunk edge can change the light of the neighbor as well.
 * Each chunk keeps a bit per neighbor that is within light range of something
 * it changed.
 */
public final class RelightQueue {
    private static final Logger LOG = Logger.getLogger(RelightQueue.class.getName());

    private static final boolean BULK = LightHandles.RELIGHT != null;
    private static final int SLICE = 256;
    private static final int ALL_EDGES = 0xff;
    private static final Object VISITED = Boolean.TRUE;

    // (DX[i], DZ[i]): east, west, south, north, then the corners
    private static final int[] DX = {1, -1, 0, 0, 1, -1, 1, -1};
    private static final int[] DZ = {0, 0, 1, -1, 1, 1, -1, -1};

    private final PasteWorld world;
    private final Object light;
    private final List<PasteChunk> dirty;

    private final LongMap<Object> seen = new LongMap<>();
    private final List<Object> positions = new ArrayList<>();
    private final ArrayDeque<PasteChunk> slow = new ArrayDeque<>();
    private int done;

    public RelightQueue(PasteWorld world, Object light, List<PasteChunk> dirty) {
        this.world = world;
        this.light = light;
        this.dirty = dirty;
    }

    /**
     * Mark the neighbors a write at the cell can leave with stale light.
     */
    public void note(PasteChunk chunk, int localX, int y, int localZ, Object before, int beforeTraits, Object next, int nextTraits)
            throws Throwable {
        if (chunk.lightEdges == ALL_EDGES) return;
        if (!affects(before, beforeTraits, next, nextTraits)) return;
        if (BULK) chunk.lightEdges |= reach(localX, localZ);
        else chunk.lit.add(y << 8 | localZ << 4 | localX);
    }

    /**
     * The neighbors {@code draft} of {@code tile} can leave with stale light.
     * Its own cells are noted in it.
     */
    public int edges(PackedBlocks tile, Object[] states, SectionDraft draft, StateTraits traits) throws Throwable {
        int edges = 0;
        for (int i = draft.from; i < draft.until && !done(edges); i++) {
            Object before = states[tile.expectedSlot(i)];
            Object next = states[tile.targetSlot(i)];
            if (!affects(before, traits.of(before), next, traits.of(next))) continue;
            if (BULK) edges |= reach(tile.cell(i) & 15, tile.cell(i) >> 4 & 15);
            else draft.lit.add(tile.cell(i));
        }
        return edges;
    }

    /**
     * Whether no write can add anything: the chunk and all around it are relit anyway.
     */
    public static boolean done(int edges) {
        return BULK && edges == ALL_EDGES;
    }

    public static boolean affects(Object before, int beforeTraits, Object next, int nextTraits) throws Throwable {
        return (beforeTraits & StateTraits.AIR) != (nextTraits & StateTraits.AIR)
                || (boolean) LightHandles.DIFFERS.invokeExact(before, next);
    }

    /**
     * Turn the edge bits of every dirty chunk into the chunks to relight.
     */
    public void queue() {
        for (PasteChunk chunk : dirty) {
            if (chunk.lit.size > 0) slow.add(chunk);
            int edges = chunk.lightEdges;
            if (edges == 0) continue;
            mark(chunk.nms, chunk.cx, chunk.cz);
            for (int i = 0; i < DX.length; i++) {
                if ((edges & (1 << i)) != 0) mark(null, chunk.cx + DX[i], chunk.cz + DZ[i]);
            }
        }
    }

    /**
     * Hand the queued chunks to the light engine; one that takes no whole chunks
     * gets block by block what fits before {@code deadline}.
     *
     * @return {@code true} when nothing is left.
     */
    public boolean run(long deadline) {
        while (!slow.isEmpty()) {
            PasteChunk chunk = slow.peek();
            int until = Math.min(done + SLICE, chunk.lit.size);
            world.relight(chunk.cx, chunk.cz, chunk.lit.cells, done, until);
            done = until;
            if (done == chunk.lit.size) {
                chunk.lit.size = 0;
                slow.remove();
                done = 0;
            }
            if (!slow.isEmpty() && deadline != Long.MAX_VALUE && System.nanoTime() - deadline >= 0) return false;
        }
        if (positions.isEmpty()) {
            seen.clear();
            return true;
        }
        try {
            LightHandles.RELIGHT.invokeExact(light, positions, (Consumer<Object>) null, (IntConsumer) null);
        } catch (Throwable failure) {
            LOG.log(Level.WARNING, "Chunk relight after a rollback paste failed.", failure);
        } finally {
            positions.clear();
            seen.clear();
        }
        return true;
    }

    public static int reach(int localX, int localZ) {
        int edges = 0;
        if (localX >= 1) edges |= 1;
        if (localX <= 14) edges |= 2;
        if (localZ >= 1) edges |= 4;
        if (localZ <= 14) edges |= 8;
        if ((16 - localX) + (16 - localZ) <= 15) edges |= 16;
        if ((localX + 1) + (16 - localZ) <= 15) edges |= 32;
        if ((16 - localX) + (localZ + 1) <= 15) edges |= 64;
        if ((localX + 1) + (localZ + 1) <= 15) edges |= 128;
        return edges;
    }

    private void mark(Object known, int cx, int cz) {
        long key = LongMap.key(cx, cz);
        if (seen.get(key) != null) return;
        try {
            Object chunk = known != null ? known : ChunkHandles.GET_CHUNK.invokeExact(world.getLevel(), cx, cz);
            if (chunk == null) return;
            Object pos = ChunkHandles.GET_POS.invokeExact(chunk);
            seen.put(key, VISITED);
            positions.add(pos);
        } catch (Throwable failure) {
            LOG.log(Level.FINE, "A neighbor chunk was left out of the relight.", failure);
        }
    }
}
