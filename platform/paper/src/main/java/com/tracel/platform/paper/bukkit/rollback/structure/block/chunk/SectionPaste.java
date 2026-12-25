package com.tracel.platform.paper.bukkit.rollback.structure.block.chunk;

import com.tracel.engine.model.rollback.PackedBlocks;
import com.tracel.platform.paper.bukkit.rollback.structure.block.StateTraits;
import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.ChunkHandles;
import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.SectionHandles;

import java.util.Arrays;

/**
 * Writes a run of blocks into one section in a single pass over its packed palette IDs.
 *
 * <p>Only a block that stands exactly as expected is written; the run ends at the first cell that is anything
 * else. When both sides are {@link StateTraits#PLAIN}, all the section counts is how many blocks it has. The
 * rest goes through the section itself, which keeps its other counts.
 *
 * <p>Ids are asked of the palette once and hold for as long as the section keeps the same data: a palette
 * only ever grows.
 */
public final class SectionPaste {
    private static final int CELL = 0xfff;
    private static final int UNKNOWN = -1;
    private static final int ABSENT = -2;
    private static final int LISTED = 256; // A bigger palette is the registry itself and is not searched

    private final StateTraits traits;

    // By slot of the tile's shapes
    private Object[] states;
    private int[] ids = new int[0];
    private int[] solid = new int[0];
    private boolean[] plain = new boolean[0];
    private boolean[] tree = new boolean[0];

    // Of the section
    private Object data;
    private Object palette;
    private long[] words;
    private int bits;
    private int perWord;

    public int end;
    int more;

    public boolean villages;

    public SectionPaste(StateTraits traits) {
        this.traits = traits;
    }

    /**
     * Writes {@code tile} from block {@code from} on, as far as {@code section} and the plan agree.
     * {@code states} are the tile's shapes, {@code null} for one that cannot be written this way.
     * {@link #end} is where it stopped, also when it throws.
     */
    public void write(Object section, PackedBlocks tile, Object[] states, int from) throws Throwable {
        end = from;
        more = 0;
        Object container = SectionHandles.STATES.invokeExact(section);
        synchronized (container) {
            try {
                fill(container, section, tile, states, from);
            } finally {
                count(section, more);
            }
        }
    }

    /**
     * {@link #write} into {@code container}, which is nobody's yet:
     * only what is {@link StateTraits#PLAIN}, and {@link #more} is left
     * for the section to be told.
     */
    public void draft(Object container, PackedBlocks tile, Object[] states, int from) throws Throwable {
        fill(container, null, tile, states, from);
    }

    /**
     * Tells {@code section} it has {@code more} blocks.
     */
    static void count(Object section, int more) throws Throwable {
        short count = (short) SectionHandles.GET_COUNT.invokeExact(section);
        SectionHandles.SET_COUNT.invokeExact(section, (short) (count + more));
    }

    private void fill(Object container, Object section, PackedBlocks tile, Object[] states, int from) throws Throwable {
        end = from;
        more = 0;
        if (states != this.states) use(states);
        look(container);
        int height = tile.cell(from) >> 12;
        for (; end < tile.size(); end++) {
            int cell = tile.cell(end);
            int target = tile.targetSlot(end);
            int expected = tile.expectedSlot(end);
            if (cell >> 12 != height || states[target] == null || states[expected] == null || tree[target]) break;
            if (states[target] == states[expected] || !stands(cell & CELL, expected)) break;
            if (plain[target] && plain[expected]) {
                put(container, cell & CELL, target);
                more += solid[target] - solid[expected];
            } else {
                if (section == null) break;
                Object was = ChunkHandles.SET_STATE.invokeExact(
                        section, cell & 15, cell >> 8 & 15, cell >> 4 & 15, states[target], true
                );
                look(container);
            }
        }
    }

    private boolean stands(int cell, int slot) throws Throwable {
        if (ids[slot] < 0) ids[slot] = find(states[slot]);
        if (bits == 0) return ids[slot] == 0;
        int index = cell / perWord;
        int shift = (cell - index * perWord) * bits;
        return ((int) (words[index] >>> shift) & (1 << bits) - 1) == ids[slot];
    }

    private void put(Object container, int cell, int slot) throws Throwable {
        if (ids[slot] < 0) {
            int id = (int) SectionHandles.ID_FOR.invokeExact(palette, states[slot], container);
            look(container);
            ids[slot] = id;
        }
        int index = cell / perWord;
        int shift = (cell - index * perWord) * bits;
        words[index] = words[index] & ~((1L << bits) - 1 << shift) | (long) ids[slot] << shift;
    }

    private void use(Object[] states) throws Throwable {
        this.states = states;
        data = null;
        if (ids.length < states.length) {
            ids = new int[states.length];
            solid = new int[states.length];
            plain = new boolean[states.length];
            tree = new boolean[states.length];
        }
        villages = false;
        for (int slot = 0; slot < states.length; slot++) {
            int bits = states[slot] == null ? 0 : traits.of(states[slot]);
            solid[slot] = (bits & StateTraits.AIR) == 0 ? 1 : 0;
            plain[slot] = (bits & StateTraits.PLAIN) != 0;
            tree[slot] = bits >> StateTraits.TREE != 0;
            villages |= (bits & StateTraits.POI) != 0;
        }
    }

    private void look(Object container) throws Throwable {
        Object live = SectionHandles.DATA.invokeExact(container);
        if (live == data) return;
        data = live;
        palette = SectionHandles.PALETTE.invokeExact(live);
        Object storage = SectionHandles.STORAGE.invokeExact(live);
        words = (long[]) SectionHandles.RAW.invokeExact(storage);
        bits = (int) SectionHandles.BITS.invokeExact(storage);
        perWord = bits == 0 ? 1 : Long.SIZE / bits;
        Arrays.fill(ids, UNKNOWN);
    }

    private int find(Object state) throws Throwable {
        int size = (int) SectionHandles.PALETTE_SIZE.invokeExact(palette);
        if (size > LISTED) return (int) SectionHandles.ID_FOR.invokeExact(palette, state, (Object) null);
        for (int id = 0; id < size; id++) {
            Object value = SectionHandles.VALUE_FOR.invokeExact(palette, id);
            if (value == state) return id;
        }
        return ABSENT;
    }
}
