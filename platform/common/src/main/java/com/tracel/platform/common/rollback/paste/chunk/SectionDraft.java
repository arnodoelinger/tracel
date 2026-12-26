package com.tracel.platform.common.rollback.paste.chunk;

import com.tracel.engine.model.rollback.PackedBlocks;
import com.tracel.platform.common.rollback.paste.bridge.SectionHandles;

import java.util.Arrays;

/**
 * A section with blocks {@code from}..{@code until} of a tile already in it,
 * built beside the live one.
 *
 * <p>It goes in only if the live section still is what the draft was made of.
 * If not, nothing is lost, because those blocks are written one by one.
 */
public final class SectionDraft {
    public final int from;
    public final int until;

    public final long[] cells = new long[64];

    public final long[] columns = new long[4];
    public final int[] tops = new int[256];

    public int lightEdges;
    public final Cells lit = new Cells();

    private final Object section;
    private final Object base;
    private final long[] words;
    private final Object data;
    private final int more;

    private SectionDraft(int from, int until, Object section, Object base, long[] words, Object data, int more) {
        this.from = from;
        this.until = until;
        this.section = section;
        this.base = base;
        this.words = words;
        this.data = data;
        this.more = more;
    }

    /**
     * Builds the blocks of {@code tile} from {@code from} on, all of section {@code index}
     * of {@code chunk}, on top of what was built there before.
     * {@code null} when fewer than {@code least} go in.
     */
    @SuppressWarnings("SynchronizationOnLocalVariableOrMethodParameter")
    public static SectionDraft of(PasteChunk chunk, int index, SectionPaste runs, PackedBlocks tile, Object[] states, int from, int least)
            throws Throwable {
        Object section = chunk.sections[index];
        Object below = chunk.drafted[index];
        Object container = below != null ? below : SectionHandles.STATES.invokeExact(section);
        Object base;
        long[] words;
        Object copy;
        synchronized (container) {
            base = SectionHandles.DATA.invokeExact(container);
            words = wordsOf(base).clone();
            copy = SectionHandles.COPY.invokeExact(container);
        }
        runs.draft(copy, tile, states, from);
        if (runs.end - from < least) return null;
        chunk.drafted[index] = copy;
        Object data = SectionHandles.DATA.invokeExact(copy);
        SectionDraft draft = new SectionDraft(from, runs.end, section, base, words, data, runs.more);
        draft.map(tile);
        return draft;
    }

    /**
     * Puts this in place of what {@code section} holds, unless that has changed since.
     */
    public boolean swapInto(Object section) throws Throwable {
        if (section != this.section) return false;
        Object container = SectionHandles.STATES.invokeExact(section);
        synchronized (container) {
            Object live = SectionHandles.DATA.invokeExact(container);
            if (live != base || !Arrays.equals(wordsOf(live), words)) return false;
            SectionHandles.SET_DATA.invokeExact(container, data);
            SectionPaste.count(section, more);
        }
        return true;
    }

    private void map(PackedBlocks tile) {
        for (int i = from; i < until; i++) {
            int cell = tile.cell(i);
            int column = cell & 255;
            cells[cell >> 6 & 63] |= 1L << cell;
            columns[column >> 6] |= 1L << column;
            tops[column] = cell >> 8; // Cells come lowest first
        }
    }

    private static long[] wordsOf(Object data) throws Throwable {
        Object storage = SectionHandles.STORAGE.invokeExact(data);
        return (long[]) SectionHandles.RAW.invokeExact(storage);
    }
}
