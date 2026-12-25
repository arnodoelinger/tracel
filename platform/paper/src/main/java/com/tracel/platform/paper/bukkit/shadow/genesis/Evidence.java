package com.tracel.platform.paper.bukkit.shadow.genesis;

import com.tracel.platform.paper.bukkit.shadow.chunk.ChunkParts.Parts;
import com.tracel.platform.paper.bukkit.shadow.chunk.SectionHandles;
import com.tracel.platform.paper.bukkit.shadow.chunk.SectionShadow;

import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holds the outcomes of a {@link Rehearsal} against the world as it is now.
 */
final class Evidence {
    private static final Set<String> STONES = Set.of("granite", "diorite", "andesite", "tuff");
    private static final Set<String> ORES =
            Set.of("dirt", "gravel", "sand", "clay", "blackstone", "magma_block", "soul_sand");

    private final SectionHandles handles;
    private final Rehearsal rehearsal;
    private final Map<Long, List<SectionShadow>> live;

    private final Map<Section, SectionShadow.Reader> readers = new ConcurrentHashMap<>();
    private final Map<Object, Kind> kinds = new ConcurrentHashMap<>();
    private final Set<Object> placed = new HashSet<>();

    private enum Kind { STONE, ORE, AIR, OTHER }

    Evidence(SectionHandles handles, Rehearsal rehearsal, Map<Long, List<SectionShadow>> live) {
        this.handles = handles;
        this.rehearsal = rehearsal;
        this.live = live;
    }

    /**
     * Notes every kind of block {@code outcome} places.
     */
    void remember(Map<Long, Parts> outcome) {
        eachWritten(outcome, (section, index, was, now) -> placed.add(now));
    }

    /**
     * Which of two neighbors was decorated later, going by where both write.
     *
     * <p>Stone blobs are written first and patches of ore and dirt later, but only over stone a chunk
     * finds there.
     *
     * <p>So whichever survived in the world tells which chunk came last.
     */
    Votes clues(Map<Long, Parts> one, Map<Long, Parts> other) {
        Tally tally = new Tally();
        eachDispute(one, other, (section, mine, its) -> {
            Object bare = rehearsal.standing(section.chunk).sections()[section.y];
            if (bare == null || mine == bare || its == bare) return;
            SectionShadow.Reader before = SectionShadow.over(handles, bare).reader(handles);
            eachBlock(mine, its, (index, inOne, inOther) -> {
                Object was = handles.block(before.state(index));
                Kind kind = kindOf(inOne);
                if (inOne == was || inOther == was || kind != kindOf(inOther)) return;
                if (kind != Kind.STONE && kind != Kind.ORE) return;
                Object stands = standingAt(section, index);
                if (stands == inOne) tally.add(kind == Kind.STONE);
                else if (stands == inOther) tally.add(kind != Kind.STONE);
            });
        });
        return tally.votes();
    }

    /**
     * Which of two outcomes looks more like the world.
     */
    Votes ballots(Map<Long, Parts> one, Map<Long, Parts> other) {
        Tally tally = new Tally();
        eachDispute(one, other, (section, mine, its) -> eachBlock(mine, its, (index, inOne, inOther) -> {
            Object stands = standingAt(section, index);
            if (stands == inOne) tally.add(true);
            else if (stands == inOther) tally.add(false);
        }));
        return tally.votes();
    }

    /**
     * How many plants of {@code outcome} are not where it puts them, though nobody built there.
     */
    int guilt(Map<Long, Parts> outcome) {
        int[] guilt = {0};
        eachWritten(outcome, (section, index, was, now) -> {
            if (kindOf(was) != Kind.AIR) return;
            Object stands = standingAt(section, index);
            if (stands != null && stands != now && (stands == was || placed.contains(stands))) guilt[0]++;
        });
        return guilt[0];
    }

    /**
     * The columns of each section that {@code outcome} writes into.
     */
    Map<Section, BitSet> columns(Map<Long, Parts> outcome) {
        Map<Section, BitSet> columns = new HashMap<>();
        eachWritten(outcome, (section, index, was, now) -> columns
                .computeIfAbsent(section, it -> new BitSet(SectionShadow.LAYER))
                .set(index % SectionShadow.LAYER));
        return columns;
    }

    // Every block that differs from how the chunks stand now
    private void eachWritten(Map<Long, Parts> outcome, Written visit) {
        outcome.forEach((chunk, parts) -> eachSection(chunk, rehearsal.standing(chunk), parts, (section, was, now) ->
                eachBlock(was, now, (index, before, after) -> visit.at(section, index, before, after))));
    }

    // Every section two outcomes do not agree on
    private static void eachDispute(Map<Long, Parts> one, Map<Long, Parts> other, Pair visit) {
        one.forEach((chunk, parts) -> {
            Parts rest = other.get(chunk);
            if (rest != null) eachSection(chunk, parts, rest, visit);
        });
    }

    private static void eachSection(long chunk, Parts one, Parts other, Pair visit) {
        for (int y = 0; y < one.sections().length; y++) {
            Object mine = one.sections()[y];
            Object its = other.sections()[y];
            if (mine != null && its != null && mine != its) visit.at(new Section(chunk, y), mine, its);
        }
    }

    private void eachBlock(Object one, Object other, SectionShadow.Changed visit) {
        SectionShadow.over(handles, one).diffCopy(handles, other, (index, inOne, inOther) -> {
            Object mine = handles.block(inOne);
            Object its = handles.block(inOther);
            if (mine != its) visit.at(index, mine, its);
        });
    }

    // The block in the world, null where that is not known
    private Object standingAt(Section section, int index) {
        SectionShadow.Reader reader = readers.get(section);
        if (reader == null) {
            List<SectionShadow> sections = live.get(section.chunk);
            SectionShadow shadow = sections == null || section.y >= sections.size() ? null : sections.get(section.y);
            if (shadow == null) return null;
            readers.put(section, reader = shadow.reader(handles));
        }
        return handles.block(reader.state(index));
    }

    private Kind kindOf(Object block) {
        return kinds.computeIfAbsent(block, it -> {
            // Block{minecraft:stone}
            String name = it.toString();
            name = name.substring(name.indexOf(':') + 1).replace("}", "");
            if (STONES.contains(name)) return Kind.STONE;
            if (name.endsWith("air")) return Kind.AIR;
            return ORES.contains(name) || name.endsWith("_ore") ? Kind.ORE : Kind.OTHER;
        });
    }

    record Section(long chunk, int y) { }

    /**
     * How many blocks speak for the one and how many for the other.
     */
    record Votes(int ones, int others) {
        private static final double CLEAR = 0.7;
        private static final int CHANCE = 3; // This many may be there by accident

        int sum() {
            return ones - others;
        }

        boolean isTie() {
            return ones == others;
        }

        /**
         * Whether asking again could hardly change it. No votes at all are clear too:
         * it does not matter then.
         */
        boolean isClear() {
            int all = ones + others;
            return all == 0 || (double) Math.abs(sum()) / (all + CHANCE) >= CLEAR;
        }
    }

    private static final class Tally {
        private int ones;
        private int others;

        void add(boolean isForOne) {
            if (isForOne) ones++;
            else others++;
        }

        Votes votes() {
            return new Votes(ones, others);
        }
    }

    @FunctionalInterface
    private interface Written {
        void at(Section section, int index, Object was, Object now);
    }

    @FunctionalInterface
    private interface Pair {
        void at(Section section, Object one, Object other);
    }
}
