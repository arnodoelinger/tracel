package com.tracel.platform.common.shadow.genesis;

import com.tracel.platform.common.shadow.Together;
import com.tracel.platform.common.shadow.chunk.ChunkArea;
import com.tracel.platform.common.shadow.chunk.ChunkParts.Parts;
import com.tracel.platform.common.shadow.genesis.Evidence.Section;
import com.tracel.platform.common.shadow.genesis.Evidence.Votes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Trees, ores and the like, given to the chunks in the order the world once did.
 */
final class FeatureOrder {
    private final Rehearsal rehearsal;
    private final Evidence evidence;
    private final Rehearsal.Stage stage;
    private final Runnable step;

    // For a chunk that waits, the neighbors that were before it
    private final Map<Long, Set<Long>> before = new LinkedHashMap<>();

    // Neighbors that nothing tells apart
    private final Map<Long, Set<Long>> unsure = new HashMap<>();

    // Until something around them changes
    private final Map<Long, Map<Long, Parts>> alone = new HashMap<>();
    private final Map<Pair, Votes> answered = new HashMap<>();

    FeatureOrder(Rehearsal rehearsal, Evidence evidence, Rehearsal.Stage stage, Runnable step) {
        this.rehearsal = rehearsal;
        this.evidence = evidence;
        this.stage = stage;
        this.step = step;
    }

    /**
     * Decorates all of {@code chunks}.
     */
    void run(List<Long> chunks) {
        for (long chunk : chunks) before.put(chunk, new HashSet<>());
        alone.putAll(each(chunks, it -> {
            Map<Long, Parts> parts = rehearsal.of(it);
            step.run();
            return parts;
        }));
        for (long chunk : chunks) evidence.remember(alone.get(chunk));
        settleTheObvious(chunks);
        while (!before.isEmpty()) {
            List<Long> ready = ready();
            acquitTheSettled(ready);
            List<Long> next = ready.stream().filter(it -> doubtsOf(it).isEmpty()).toList();
            if (next.isEmpty()) referendum(ready);
            else decorate(apart(next));
        }
    }

    // Neighbors with clear clues are put in order, those that write into one place without any become suspects
    private void settleTheObvious(List<Long> chunks) {
        Map<Long, Map<Section, BitSet>> written = each(chunks, it -> evidence.columns(alone.get(it)));
        List<Pair> neighbors = new ArrayList<>();
        for (long a : chunks) for (long b : ChunkArea.around(a, 1).chunks()) {
            if (b > a && before.containsKey(b)) neighbors.add(new Pair(a, b));
        }
        each(neighbors, it -> evidence.clues(alone.get(it.a), alone.get(it.b))).forEach((pair, clues) -> {
            if (clues.isClear() && !clues.isTie()) verdict(pair, clues);
            else if (meet(written.get(pair.a), written.get(pair.b))) suspect(pair);
        });
    }

    // Those that wait for nobody, or for as few as there are when all wait in a circle
    private List<Long> ready() {
        List<Long> free = before.keySet().stream().filter(it -> before.get(it).isEmpty()).toList();
        if (!free.isEmpty()) return free;
        return List.of(before.keySet().stream().min(Comparator.comparingInt(it -> before.get(it).size())).orElseThrow());
    }

    // Others may have settled in the meantime who goes first
    private void acquitTheSettled(List<Long> ready) {
        for (long a : ready) for (long b : List.copyOf(doubtsOf(a))) if (follows(b, a)) acquit(new Pair(a, b));
    }

    private void decorate(List<Long> chunks) {
        each(chunks, it -> {
            stage.decorate(it, Map.of());
            step.run();
            return true;
        });
        chunks.forEach(this::done);
    }

    private void done(long chunk) {
        before.remove(chunk);
        for (Set<Long> earlier : before.values()) earlier.remove(chunk);
        unsure.remove(chunk);
        for (Set<Long> others : unsure.values()) others.remove(chunk);
        rehearsal.forget(chunk);
        // It wrote into its neighbors, and theirs may have read that
        ChunkArea near = ChunkArea.around(chunk, 2);
        alone.keySet().removeIf(near::has);
        answered.keySet().removeIf(it -> near.has(it.a) || near.has(it.b));
    }

    // Both ways, now that all that is known to be before them stands
    private void referendum(List<Long> ready) {
        List<Pair> both = new ArrayList<>();
        List<Pair> one = new ArrayList<>(); // Who still waits for others answers worse
        Set<Long> known = new HashSet<>(ready);
        for (long a : ready) for (long b : doubtsOf(a)) {
            if (!known.contains(b)) one.add(new Pair(a, b));
            else if (a < b) both.add(new Pair(a, b));
        }
        // The rest is asked again when more stands around them
        if (settle(both) || settle(one)) return;
        Set<Long> candidates = new LinkedHashSet<>();
        for (List<Pair> pairs : List.of(both, one)) for (Pair pair : pairs) {
            candidates.add(pair.a);
            candidates.add(pair.b);
        }
        candidates.removeIf(it -> !before.get(it).isEmpty());
        appoint(candidates);
    }

    // Asks about all of them; whether any answer was clear
    private boolean settle(List<Pair> pairs) {
        boolean any = false;
        for (Map.Entry<Pair, Votes> answer : poll(pairs).entrySet()) {
            Votes votes = answer.getValue();
            if (!votes.isClear()) continue;
            any = true;
            acquit(answer.getKey());
            if (!votes.isTie()) verdict(answer.getKey(), votes);
        }
        return any;
    }

    // Nobody won: the least guilty goes before all it argues with
    private void appoint(Collection<Long> candidates) {
        long winner = each(candidates, it -> evidence.guilt(alone.get(it))).entrySet().stream()
                .min(Map.Entry.comparingByValue()).orElseThrow().getKey();
        for (long other : List.copyOf(doubtsOf(winner))) {
            acquit(new Pair(winner, other));
            putBefore(winner, other);
        }
    }

    private Map<Pair, Votes> poll(List<Pair> pairs) {
        List<Pair> open = pairs.stream().filter(it -> !answered.containsKey(it)).toList();
        Set<Long> asked = new LinkedHashSet<>();
        for (Pair pair : open) {
            asked.add(pair.a);
            asked.add(pair.b);
        }
        interrogate(asked);
        answered.putAll(each(open, this::ballots));
        Map<Pair, Votes> answers = new LinkedHashMap<>();
        for (Pair pair : pairs) answers.put(pair, answered.get(pair));
        return answers;
    }

    private Votes ballots(Pair pair) {
        return evidence.ballots(
                rehearsal.after(alone.get(pair.b), pair.a),
                rehearsal.after(alone.get(pair.a), pair.b)
        );
    }

    // What each would do if it were next
    private void interrogate(Collection<Long> chunks) {
        alone.putAll(each(chunks.stream().filter(it -> !alone.containsKey(it)).toList(), rehearsal::of));
    }

    // Votes for the first of the pair say that it was decorated last
    private void verdict(Pair pair, Votes votes) {
        if (votes.sum() > 0) putBefore(pair.b, pair.a);
        else putBefore(pair.a, pair.b);
    }

    // Two hints may contradict each other: the earlier one stays
    private void putBefore(long first, long last) {
        if (!follows(first, last)) before.get(last).add(first);
    }

    private void suspect(Pair pair) {
        unsure.computeIfAbsent(pair.a, _ -> new HashSet<>()).add(pair.b);
        unsure.computeIfAbsent(pair.b, _ -> new HashSet<>()).add(pair.a);
    }

    private void acquit(Pair pair) {
        doubtsOf(pair.a).remove(pair.b);
        doubtsOf(pair.b).remove(pair.a);
    }

    private Set<Long> doubtsOf(long chunk) {
        return unsure.computeIfAbsent(chunk, _ -> new HashSet<>());
    }

    // Through others as well
    private boolean follows(long last, long first) {
        Set<Long> met = new HashSet<>();
        Deque<Long> left = new ArrayDeque<>();
        left.push(last);
        while (!left.isEmpty()) for (long earlier : before.getOrDefault(left.pop(), Set.of())) {
            if (earlier == first) return true;
            if (met.add(earlier)) left.push(earlier);
        }
        return false;
    }

    private static boolean meet(Map<Section, BitSet> one, Map<Section, BitSet> other) {
        return one.entrySet().stream().anyMatch(it -> {
            BitSet columns = other.get(it.getKey());
            return columns != null && columns.intersects(it.getValue());
        });
    }

    // As many as can be decorated at once: no two write into the same chunk
    private static List<Long> apart(List<Long> chunks) {
        List<Long> taken = new ArrayList<>();
        for (long chunk : chunks) {
            ChunkArea near = ChunkArea.around(chunk, 2);
            if (taken.stream().noneMatch(near::has)) taken.add(chunk);
        }
        return taken;
    }

    // In the order of things
    private static <T, R> Map<T, R> each(Collection<T> things, Function<T, R> work) {
        List<R> done = Together.WORKERS.all(things, work);
        Map<T, R> results = new LinkedHashMap<>();
        int next = 0;
        for (T thing : things) results.put(thing, done.get(next++));
        return results;
    }

    private record Pair(long a, long b) { }
}
