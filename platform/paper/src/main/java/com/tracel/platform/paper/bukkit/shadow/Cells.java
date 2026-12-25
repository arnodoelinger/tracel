package com.tracel.platform.paper.bukkit.shadow;

/**
 * A block's place in its chunk as one number: {@code y}, then four bits of {@code z},
 * then four of {@code x}.
 */
final class Cells {
    private Cells() { }

    static int bottomOf(int sectionY) {
        return sectionY << 12;
    }

    static int xOf(int chunkX, int cell) {
        return chunkX << 4 | cell & 15;
    }

    static int yOf(int cell) {
        return cell >> 8;
    }

    static int zOf(int chunkZ, int cell) {
        return chunkZ << 4 | cell >>> 4 & 15;
    }
}
