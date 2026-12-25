package com.tracel.platform.paper.bukkit.shadow.chunk;

import org.bukkit.Chunk;
import org.bukkit.World;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The chunks a world has, without loading a single one: region files begin
 * with a list of theirs.
 */
public final class WorldChunks {
    private static final Pattern NAME = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private static final int SIDE = 32; // Of a region file, in chunks
    private static final ChunkArea EVERYWHERE =
            new ChunkArea(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);

    private WorldChunks() { }

    /**
     * Those of {@code world} within {@code area}, or all of them without one.
     * Reads files, so it takes a while.
     */
    public static Set<Long> of(World world, ChunkArea area) {
        ChunkArea within = area == null ? EVERYWHERE : area;
        Set<Long> found = new HashSet<>();
        // Not saved yet, perhaps
        for (Chunk chunk : world.getLoadedChunks()) add(chunk.getX(), chunk.getZ(), within, found);
        Path files = world.getWorldPath().resolve("region");
        if (!Files.isDirectory(files)) return found;
        try (DirectoryStream<Path> all = Files.newDirectoryStream(files, "*.mca")) {
            for (Path file : all) addSaved(file, within, found);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return found;
    }

    private static void addSaved(Path file, ChunkArea within, Set<Long> found) throws IOException {
        Matcher name = NAME.matcher(file.getFileName().toString());
        if (!name.matches()) return;
        int x0 = Integer.parseInt(name.group(1)) * SIDE;
        int z0 = Integer.parseInt(name.group(2)) * SIDE;
        if (x0 + SIDE <= within.minX() || x0 > within.maxX() || z0 + SIDE <= within.minZ() || z0 > within.maxZ()) return;
        if (Files.size(file) < SIDE * SIDE * Integer.BYTES) return; // Made, but nothing in it yet
        try (DataInputStream header = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            for (int i = 0; i < SIDE * SIDE; i++) {
                if (header.readInt() != 0) add(x0 + i % SIDE, z0 + i / SIDE, within, found);
            }
        }
    }

    private static void add(int x, int z, ChunkArea within, Set<Long> found) {
        long key = AreaChunks.key(x, z);
        if (within.has(key)) found.add(key);
    }
}
