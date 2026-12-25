package com.tracel.platform.paper.bukkit.shadow.chunk;

/**
 * A block's place in its chunk as one number: {@code y}, then four bits of {@code z},
 * then four of {@code x}.
 */
public final class Cells {
    private Cells() { }

    public static int bottomOf(int sectionY) {
        return sectionY << 12;
    }

    public static int xOf(int chunkX, int cell) {
        return chunkX << 4 | cell & 15;
    }

    public static int yOf(int cell) {
        return cell >> 8;
    }

    public static int zOf(int chunkZ, int cell) {
        return chunkZ << 4 | cell >>> 4 & 15;
    }
}
