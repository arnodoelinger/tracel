package com.tracel.platform.paper.bukkit.rollback.structure.block.finish;

import com.tracel.platform.paper.bukkit.rollback.structure.block.StateTraits;
import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.HeightmapHandles;
import com.tracel.platform.paper.bukkit.rollback.structure.block.chunk.PasteChunk;
import com.tracel.platform.paper.bukkit.rollback.structure.block.chunk.SectionDraft;

import java.util.List;

/**
 * Brings the four surface heightmaps of a chunk up to date once a paste is done with it,
 * instead of after every write.
 */
public final class HeightmapSettler {
    private static final int NONE = Integer.MIN_VALUE;

    private final StateTraits traits;
    private final List<PasteChunk> dirty;

    public HeightmapSettler(StateTraits traits, List<PasteChunk> dirty) {
        this.traits = traits;
        this.dirty = dirty;
    }

    /**
     * Marks column {@code (localX, localZ)} at height {@code y} as modified
     * and ensures the chunk is queued for settling.
     */
    public void note(PasteChunk chunk, int localX, int y, int localZ) {
        int column = (localZ << 4) | localX;
        chunk.columns[column >> 6] |= 1L << (column & 63);
        list(chunk);
        if (y > chunk.columnTop[column]) {
            chunk.columnTop[column] = y;
        }
    }

    /**
     * {@link #note} for every column {@code draft} wrote in.
     */
    public void note(PasteChunk chunk, SectionDraft draft) {
        list(chunk);
        for (int word = 0; word < 4; word++) {
            chunk.columns[word] |= draft.columns[word];
            for (long left = draft.columns[word]; left != 0; left &= left - 1) {
                int column = word << 6 | Long.numberOfTrailingZeros(left);
                chunk.columnTop[column] = Math.max(chunk.columnTop[column], draft.tops[column]);
            }
        }
    }

    /**
     * Updates heightmaps for every modified column in {@code chunk}.
     */
    void settle(PasteChunk chunk) throws Throwable {
        for (int column = 0; column < 256; column++) {
            if ((chunk.columns[column >> 6] & (1L << (column & 63))) == 0) continue;
            settleColumn(chunk, column & 15, column >> 4, chunk.columnTop[column]);
        }
    }

    private void list(PasteChunk chunk) {
        if (chunk.listed) return;
        chunk.listed = true;
        dirty.add(chunk);
    }

    private void settleColumn(PasteChunk chunk, int localX, int localZ, int top) throws Throwable {
        int lowest = chunk.minSection << 4;

        int motionAt = firstAvailable(chunk.motion, localX, localZ);
        int leavesAt = firstAvailable(chunk.motionNoLeaves, localX, localZ);
        int oceanAt = firstAvailable(chunk.ocean, localX, localZ);
        int surfaceAt = firstAvailable(chunk.surface, localX, localZ);

        boolean motion = motionAt != NONE;
        boolean leaves = leavesAt != NONE;
        boolean ocean = oceanAt != NONE;
        boolean surface = surfaceAt != NONE;

        for (int y = top; y >= lowest && (motion || leaves || ocean || surface); y--) {
            boolean canLiftMotion = motion && y >= motionAt - 1;
            boolean canLiftLeaves = leaves && y >= leavesAt - 1;
            boolean canLiftOcean = ocean && y >= oceanAt - 1;
            boolean canLiftSurface = surface && y >= surfaceAt - 1;

            if (!canLiftMotion && !canLiftLeaves && !canLiftOcean && !canLiftSurface) break;

            Object state = chunk.stateAt(localX, y, localZ);
            if (state == null) continue;

            int bits = traits.of(state);

            if (canLiftMotion && settles(y, motionAt, bits, StateTraits.MOTION)) {
                HeightmapHandles.LIFT.invokeExact(chunk.motion, localX, y, localZ, state);
                motion = false;
            }
            if (canLiftLeaves && settles(y, leavesAt, bits, StateTraits.NO_LEAVES)) {
                HeightmapHandles.LIFT.invokeExact(chunk.motionNoLeaves, localX, y, localZ, state);
                leaves = false;
            }
            if (canLiftOcean && settles(y, oceanAt, bits, StateTraits.OCEAN)) {
                HeightmapHandles.LIFT.invokeExact(chunk.ocean, localX, y, localZ, state);
                ocean = false;
            }
            if (canLiftSurface && settles(y, surfaceAt, bits, StateTraits.SURFACE)) {
                HeightmapHandles.LIFT.invokeExact(chunk.surface, localX, y, localZ, state);
                surface = false;
            }
        }
    }

    private static boolean settles(int y, int at, int bits, int flag) {
        return (bits & flag) != 0 || y == at - 1;
    }

    private static int firstAvailable(Object heightmap, int localX, int localZ) throws Throwable {
        if (heightmap == null) return NONE;
        return (int) HeightmapHandles.FIRST_AVAILABLE.invokeExact(heightmap, localX, localZ);
    }
}
