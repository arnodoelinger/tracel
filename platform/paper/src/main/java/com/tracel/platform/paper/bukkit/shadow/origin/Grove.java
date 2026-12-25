package com.tracel.platform.paper.bukkit.shadow.origin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;
import java.util.function.Predicate;

/**
 * The blocks of a wood told apart by trees: leaves belong to the trunk nearest to them.
 *
 * <p>A block's place is one number, made so that every neighbor is a fixed step away.
 */
final class Grove {
    static final long UP = 1;
    private static final long SOUTH = 1L << 12;
    private static final long EAST = 1L << 38;

    // What keeps negative coordinates above zero
    private static final int HALF = 1 << 25;
    private static final int LOW = 2048;

    private static final long[] AROUND = neighbors();

    private final Map<Long, Block> blocks = new HashMap<>();
    private final Map<Long, Tree> trees = new HashMap<>();
    private final Map<Long, String> grounds = new HashMap<>();

    static long key(int x, int y, int z) {
        return (long) (x + HALF) * EAST + (long) (z + HALF) * SOUTH + (y + LOW);
    }

    static int xOf(long at) {
        return (int) (at >>> 38) - HALF;
    }

    static int yOf(long at) {
        return (int) (at & 0xFFF) - LOW;
    }

    static int zOf(long at) {
        return (int) (at >>> 12 & 0x3FFFFFF) - HALF;
    }

    /**
     * Adds a part of a tree; {@code under} is the block below it,
     * {@code null} at the bottom of the world.
     */
    void put(long at, String state, String under) {
        Block block = new Block(state, TreeStates.isTrunk(state), TreeStates.isMushroom(state));
        blocks.put(at, block);
        if (block.isTrunk && under != null) grounds.put(at - UP, under);
    }

    void putAll(Grove other) {
        blocks.putAll(other.blocks);
        grounds.putAll(other.grounds);
    }

    String stateAt(long at) {
        Block block = blocks.get(at);
        return block == null ? null : block.state;
    }

    /**
     * What a trunk stands on, {@code null} where none does.
     */
    String groundAt(long at) {
        return grounds.get(at);
    }

    boolean isTrunk(long at) {
        Block block = blocks.get(at);
        return block != null && block.isTrunk;
    }

    /**
     * The tree the block belongs to, once they are told {@link #apart}.
     */
    Tree treeAt(long at) {
        return trees.get(at);
    }

    /**
     * Tells the trees apart and returns them all; {@code inside} says which blocks lie in the area.
     */
    Collection<Tree> apart(LongPredicate inside) {
        List<Tree> all = new ArrayList<>();
        Deque<Long> edge = new ArrayDeque<>();
        blocks.forEach((at, block) -> {
            if (block.isTrunk) gather(at, it -> it.isTrunk && it.isMushroom == block.isMushroom, all, edge);
        });
        growCrowns(edge);
        // The trunk is gone
        blocks.forEach((at, block) -> gather(at, it -> !it.isTrunk && it.isMushroom == block.isMushroom, all, edge));
        trees.forEach((at, tree) -> {
            tree.cells.add(at);
            if (isTrunk(at)) tree.logs++;
            tree.isInside |= inside.test(at);
        });
        return all;
    }

    // One tree out of everything that touches the block at root and joins it
    private void gather(long root, Predicate<Block> joins, List<Tree> all, Deque<Long> gathered) {
        if (trees.containsKey(root)) return;
        Tree tree = new Tree();
        all.add(tree);
        trees.put(root, tree);
        Deque<Long> open = new ArrayDeque<>();
        open.push(root);
        while (!open.isEmpty()) {
            long at = open.pop();
            gathered.add(at);
            for (long step : AROUND) {
                Block near = blocks.get(at + step);
                if (near != null && joins.test(near) && trees.putIfAbsent(at + step, tree) == null) open.push(at + step);
            }
        }
    }

    // From all trunks at once, a step at a time, so that every leaf goes to the nearest one
    private void growCrowns(Deque<Long> edge) {
        while (!edge.isEmpty()) {
            long at = edge.remove();
            Tree tree = trees.get(at);
            boolean isMushroom = blocks.get(at).isMushroom;
            for (long step : AROUND) {
                Block near = blocks.get(at + step);
                if (near == null || near.isTrunk || near.isMushroom != isMushroom) continue;
                if (trees.putIfAbsent(at + step, tree) == null) edge.add(at + step);
            }
        }
    }

    private static long[] neighbors() {
        long[] steps = new long[26];
        int count = 0;
        for (long x = -1; x <= 1; x++) for (long z = -1; z <= 1; z++) for (long y = -1; y <= 1; y++) {
            if (x != 0 || z != 0 || y != 0) steps[count++] = x * EAST + z * SOUTH + y * UP;
        }
        return steps;
    }

    private record Block(String state, boolean isTrunk, boolean isMushroom) { }

    static final class Tree {
        private final List<Long> cells = new ArrayList<>();
        private int logs;
        private boolean isInside;

        List<Long> cells() {
            return cells;
        }

        boolean isInside() {
            return isInside;
        }

        boolean isWild() {
            return (cells.size() - logs) * 2 >= logs; // 200 IQ detector
        }
    }
}
