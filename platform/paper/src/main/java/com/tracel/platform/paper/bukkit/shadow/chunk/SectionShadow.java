package com.tracel.platform.paper.bukkit.shadow.chunk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The blocks of a section as they were at some moment, still packed.
 */
public final class SectionShadow {
    public static final int CELLS = 4096;
    public static final int LAYER = 256;

    private final Object palette;
    private final int bits;
    private final long[] raw;

    private SectionShadow(Object palette, int bits, long[] raw) {
        this.palette = palette;
        this.bits = bits;
        this.raw = raw;
    }

    /**
     * A copy of {@code section}, which may go on changing.
     */
    public static SectionShadow of(SectionHandles handles, Object section) {
        SectionShadow live = over(handles, section);
        return new SectionShadow(live.palette, live.bits, live.raw.clone());
    }

    /**
     * {@code section} itself, for one that nobody writes to any more.
     */
    public static SectionShadow over(SectionHandles handles, Object section) {
        Object data = handles.data(section);
        Object storage = handles.storage(data);
        return new SectionShadow(handles.palette(data), handles.bits(storage), handles.raw(storage));
    }

    /**
     * Copies of all sections of {@code chunk}, {@code null} for one it does not have.
     */
    public static List<SectionShadow> allOf(SectionHandles handles, Object chunk) {
        List<SectionShadow> copies = new ArrayList<>();
        for (Object section : handles.sections(chunk)) copies.add(section == null ? null : of(handles, section));
        return copies;
    }

    public int getBytes() {
        return raw.length * Long.BYTES;
    }

    /**
     * Tells {@code changed} of every cell that is another in {@code section}, and returns whether any is.
     */
    public boolean diff(SectionHandles handles, Object section, Changed changed) {
        SectionShadow live = over(handles, section);
        // The palette was rebuilt or resized: IDs no longer line up
        if (live.palette != palette || live.bits != bits) return diffStates(handles, live, changed);
        return diffIds(handles, live, changed);
    }

    /**
     * {@link #diff} for a {@code section} copied from the same one, whose palette is a copy with the same IDs.
     */
    public boolean diffCopy(SectionHandles handles, Object section, Changed changed) {
        SectionShadow live = over(handles, section);
        return live.bits != bits ? diffStates(handles, live, changed) : diffIds(handles, live, changed);
    }

    public Reader reader(SectionHandles handles) {
        return new Reader(handles);
    }

    private boolean diffIds(SectionHandles handles, SectionShadow live, Changed changed) {
        if (bits == 0) return false;
        int perWord = Long.SIZE / bits;
        long mask = (1L << bits) - 1;
        boolean any = false;
        for (int word = 0; word < raw.length; word++) {
            int same = Arrays.mismatch(raw, word, raw.length, live.raw, word, live.raw.length);
            if (same < 0) break;
            word += same;
            long was = raw[word];
            long now = live.raw[word];
            int first = word * perWord;
            for (int k = 0; k < perWord && first + k < CELLS; k++) {
                int before = (int) (was >>> k * bits & mask);
                int after = (int) (now >>> k * bits & mask);
                if (before == after) continue;
                any = true;
                changed.at(first + k, handles.state(palette, before), handles.state(live.palette, after));
            }
        }
        return any;
    }

    private boolean diffStates(SectionHandles handles, SectionShadow live, Changed changed) {
        Reader before = reader(handles);
        Reader after = live.reader(handles);
        boolean any = false;
        for (int index = 0; index < CELLS; index++) {
            Object was = before.state(index);
            Object now = after.state(index);
            if (was == now) continue;
            any = true;
            changed.at(index, was, now);
        }
        return any;
    }

    private int idAt(int index) {
        if (bits == 0) return 0;
        int perWord = Long.SIZE / bits;
        int word = index / perWord;
        return (int) (raw[word] >>> (index - word * perWord) * bits & (1L << bits) - 1);
    }

    @FunctionalInterface
    public interface Changed {
        void at(int index, Object was, Object now);
    }

    /**
     * Gives the state of any cell. Several threads may read at once: at worst they ask the palette twice.
     */
    public final class Reader {
        private final SectionHandles handles;
        private final Object[] states = new Object[1 << Math.min(bits, 8)];

        private Reader(SectionHandles handles) {
            this.handles = handles;
        }

        public Object state(int index) {
            int id = idAt(index);
            if (id >= states.length) return handles.state(palette, id);
            Object known = states[id];
            if (known == null) states[id] = known = handles.state(palette, id);
            return known;
        }
    }
}
