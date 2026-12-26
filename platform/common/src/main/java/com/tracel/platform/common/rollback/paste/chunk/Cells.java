package com.tracel.platform.common.rollback.paste.chunk;

import java.util.Arrays;

/**
 * Blocks of a chunk, each as {@code y << 8 | z << 4 | x}.
 */
public final class Cells {
    public int[] cells = new int[0];
    public int size;

    public void add(int cell) {
        if (size == cells.length) cells = Arrays.copyOf(cells, Math.max(64, size << 1));
        cells[size++] = cell;
    }

    public void add(Cells more) {
        if (size + more.size > cells.length) cells = Arrays.copyOf(cells, Math.max(cells.length << 1, size + more.size));
        System.arraycopy(more.cells, 0, cells, size, more.size);
        size += more.size;
    }
}
