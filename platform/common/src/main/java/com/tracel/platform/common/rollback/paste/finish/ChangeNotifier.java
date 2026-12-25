package com.tracel.platform.common.rollback.paste.finish;

import com.tracel.engine.model.rollback.PackedBlocks;
import com.tracel.platform.common.rollback.paste.PasteWorld;
import com.tracel.platform.common.rollback.paste.bridge.NotifyHandles;
import com.tracel.platform.common.rollback.paste.chunk.PasteChunk;

import java.util.Arrays;
import java.util.List;

/**
 * Tells the clients watching a chunk which of its blocks a paste changed,
 * in one go instead of per write. A chunk with {@link #MANY} of them is sent whole.
 */
public final class ChangeNotifier {
    private static final int MANY = 4096;
    private static final byte WATCH_UNKNOWN = 0;
    private static final byte WATCH_SENT = 1;
    private static final byte WATCH_SKIP = -1;

    private final PasteWorld world;
    private final Object chunkSource;
    private final Object cursor;
    private final List<PasteChunk> dirty;

    public ChangeNotifier(PasteWorld world, Object chunkSource, Object cursor, List<PasteChunk> dirty) {
        this.world = world;
        this.chunkSource = chunkSource;
        this.cursor = cursor;
        this.dirty = dirty;
    }

    /**
     * Remember that the block changed, unless nobody was sent this chunk yet.
     */
    public void queue(PasteChunk chunk, int localX, int localZ, int y) throws Throwable {
        if (chunk.holder == null) return;
        if (chunk.watch == WATCH_UNKNOWN) {
            chunk.watch = NotifyHandles.BEEN_SENT == null || (boolean) NotifyHandles.BEEN_SENT.invokeExact(chunk.holder)
                    ? WATCH_SENT
                    : WATCH_SKIP;
        }
        if (chunk.watch == WATCH_SKIP) return;

        int count = chunk.changeCount;
        if (count == MANY) return;
        int[] changes = chunk.changes;
        if (changes == null) {
            changes = chunk.changes = new int[64];
        } else if (count == changes.length) {
            changes = chunk.changes = Arrays.copyOf(changes, count << 1);
        }

        changes[count] = (y << 8) | ((localZ & 15) << 4) | (localX & 15);
        chunk.changeCount = count + 1;
    }

    /**
     * {@link #queue} for blocks {@code from}..{@code until} of {@code tile}.
     */
    public void queue(PasteChunk chunk, PackedBlocks tile, int from, int until) throws Throwable {
        for (int i = from; i < until; i++) {
            int cell = tile.cell(i);
            queue(chunk, cell & 15, cell >> 4 & 15, cell >> 8);
            if (chunk.holder == null || chunk.watch == WATCH_SKIP || chunk.changeCount == MANY) return;
        }
    }

    /**
     * Send what is queued. The queue is emptied even when sending fails;
     * a half-sent one would only go out twice.
     */
    public void flush() throws Throwable {
        try {
            for (PasteChunk chunk : dirty) {
                if (chunk.changeCount > 0) send(chunk);
            }
        } finally {
            for (PasteChunk chunk : dirty) {
                chunk.changeCount = 0;
                chunk.armed = false;
            }
        }
    }

    private void send(PasteChunk chunk) throws Throwable {
        int count = chunk.changeCount;
        if (count == MANY) {
            world.resend(chunk.cx, chunk.cz);
            return;
        }
        int[] changes = chunk.changes;
        int baseX = chunk.cx << 4;
        int baseZ = chunk.cz << 4;

        for (int i = 0; i < count; i++) {
            int packed = changes[i];
            NotifyHandles.MOVE_CURSOR.invokeExact(
                    cursor,
                    baseX | (packed & 15),
                    packed >> 8,
                    baseZ | ((packed >> 4) & 15)
            );

            if (!chunk.armed) {
                NotifyHandles.BLOCK_CHANGED.invokeExact(chunkSource, cursor);
                chunk.armed = true;
            } else {
                NotifyHandles.HOLDER_CHANGED.invokeExact(chunk.holder, cursor);
            }
        }
    }
}
