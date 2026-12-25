package com.tracel.platform.paper.bukkit.shadow.genesis;

import com.tracel.platform.paper.bukkit.shadow.chunk.AreaChunks;
import com.tracel.platform.paper.bukkit.shadow.chunk.ChunkArea;
import com.tracel.platform.paper.bukkit.shadow.chunk.ChunkParts;
import com.tracel.platform.paper.bukkit.shadow.chunk.ChunkParts.Parts;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Decorates copies of chunks to see what would come of it. Several threads may at once.
 *
 * <p>An outcome is the chunk that was decorated and the eight around it, by key:
 * features reach that far.
 */
final class Rehearsal {
    private final ChunkParts parts;
    private final Map<Long, Object> chunks;
    private final Stage stage;

    private final Map<Long, Parts> standing = new ConcurrentHashMap<>();

    // Copies to use again, one set for each thread that rehearses
    private final Queue<Map<Long, Object>> spare = new ConcurrentLinkedQueue<>();

    Rehearsal(ChunkParts parts, Map<Long, Object> chunks, Stage stage) {
        this.parts = parts;
        this.chunks = chunks;
        this.stage = stage;
    }

    /**
     * What decorating {@code chunk} next would lead to.
     */
    Map<Long, Parts> of(long chunk) {
        return after(Map.of(), chunk);
    }

    /**
     * What decorating {@code chunk} would lead to if {@code first} had already come true.
     */
    Map<Long, Parts> after(Map<Long, Parts> first, long chunk) {
        Map<Long, Parts> before = new LinkedHashMap<>();
        for (long at : ChunkArea.around(chunk, 1).chunks()) {
            Parts then = first.get(at);
            before.put(at, then == null ? standing(at) : then);
        }
        Map<Long, Object> copies = spare.poll();
        if (copies == null) copies = new HashMap<>();
        for (long at : before.keySet()) {
            Object copy = copies.computeIfAbsent(at, stage::copyOf);
            parts.put(copy, before.get(at));
            parts.detach(copy);
        }
        decorate(chunk, copies);
        Map<Long, Parts> outcome = new LinkedHashMap<>(first);
        for (long at : before.keySet()) outcome.put(at, parts.of(copies.get(at), before.get(at)));
        spare.add(copies);
        return outcome;
    }

    /**
     * How {@code chunk} is for now, before anything is tried on it.
     */
    Parts standing(long chunk) {
        return standing.computeIfAbsent(chunk, it -> parts.of(chunks.get(it)));
    }

    /**
     * {@code chunk} was decorated for real, so it and those around are not what they were.
     */
    void forget(long chunk) {
        ChunkArea.around(chunk, 1).chunks().forEach(standing.keySet()::remove);
    }

    private void decorate(long chunk, Map<Long, Object> copies) {
        List<Object> pieces = parts.piecesIn(chunks.get(chunk), (x, z) -> chunks.get(AreaChunks.key(x, z)));
        if (pieces.isEmpty()) {
            stage.decorate(chunk, copies);
            return;
        }
        // Pieces of structures are the same ones in every copy
        synchronized (this) {
            Runnable putBack = parts.remember(pieces);
            stage.decorate(chunk, copies);
            putBack.run();
        }
    }

    interface Stage {
        /**
         * An empty chunk to stand in for {@code chunk}.
         */
        Object copyOf(long chunk);

        /**
         * Decorates {@code chunk}, writing to those in {@code instead} rather than to
         * the chunks they stand for.
         */
        void decorate(long chunk, Map<Long, Object> instead);
    }
}
