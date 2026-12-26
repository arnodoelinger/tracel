package com.tracel.platform.common.shadow;

import com.tracel.platform.common.util.collection.LongHashSet;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Chunks that were looked at and need no second look, a file for each world.
 */
public final class AuditedChunks {
    private final Path folder;
    private final Map<UUID, LongHashSet> worlds = new HashMap<>();

    public AuditedChunks(Path folder) {
        this.folder = folder;
    }

    public synchronized boolean has(UUID world, long chunk) {
        return of(world).contains(chunk);
    }

    /**
     * {@code chunks} of {@code world} are done; written through before this returns.
     */
    public synchronized void mark(UUID world, Collection<Long> chunks) {
        LongHashSet known = of(world);
        List<Long> fresh = new ArrayList<>();
        for (long chunk : chunks) if (known.add(chunk)) fresh.add(chunk);
        if (fresh.isEmpty()) return;
        try {
            Files.createDirectories(folder);
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                    Files.newOutputStream(fileOf(world), StandardOpenOption.CREATE, StandardOpenOption.APPEND)))) {
                for (long chunk : fresh) out.writeLong(chunk);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private LongHashSet of(UUID world) {
        return worlds.computeIfAbsent(world, it -> read(fileOf(it)));
    }

    @SuppressWarnings("InfiniteLoopStatement")
    private static LongHashSet read(Path file) {
        LongHashSet chunks = new LongHashSet(1024);
        if (!Files.exists(file)) return chunks;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            while (true) chunks.add(in.readLong());
        } catch (EOFException end) {
            // A torn last write leaves a few bytes short of a key; the chunk is simply looked at again
            return chunks;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private Path fileOf(UUID world) {
        return folder.resolve(world + ".chunks");
    }
}
