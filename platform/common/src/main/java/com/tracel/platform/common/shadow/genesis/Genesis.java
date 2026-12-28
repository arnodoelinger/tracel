package com.tracel.platform.common.shadow.genesis;

import com.tracel.platform.common.shadow.Together;
import com.tracel.platform.common.shadow.chunk.AreaChunks;
import com.tracel.platform.common.shadow.chunk.ChunkArea;
import com.tracel.platform.common.shadow.chunk.ChunkParts;
import com.tracel.platform.common.shadow.chunk.SectionHandles;
import com.tracel.platform.common.shadow.chunk.SectionShadow;
import com.tracel.platform.common.rollback.world.LiveWorld;
import com.tracel.engine.model.world.block.BlockShape;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Chunks as the world generated them, made again without touching the world.
 */
public final class Genesis {
    private final SectionHandles handles;
    private final ChunkParts parts;
    private final GenesisHandles server;

    private static final int FEATURES_REACH = 1;

    /**
     * Throws on a server that makes its chunks where plugin does not look.
     */
    public Genesis(SectionHandles handles) throws ReflectiveOperationException {
        this.handles = handles;
        parts = new ChunkParts(handles);
        server = new GenesisHandles();
    }

    /**
     * The chunks of {@code area} as generation leaves them, by key.
     */
    public Map<Long, Object> make(LiveWorld world, ChunkArea area) {
        return make(world, area, Map.of(), () -> { });
    }

    /**
     * {@link #make(LiveWorld, ChunkArea)}, with features placed in the order that fits
     * {@code live} best: the world as it is now, sections by chunk.
     * <p>{@code step} is told of every one of {@link #stepsOf} it has done.
     */
    public Map<Long, Object> make(LiveWorld world, ChunkArea area, Map<Long, List<SectionShadow>> live, Runnable step) {
        return Together.WORKERS.one(() -> new Run(world, area, step).finish(live));
    }

    /**
     * How many steps it takes to make {@code area}: each chunk is shaped, tried out,
     * and then decorated.
     */
    public static int stepsOf(ChunkArea area) {
        return 3 * area.wider(FEATURES_REACH).chunks().size();
    }

    /**
     * The block of {@code chunk} in this {@code state} with what is kept at it, {@code null}
     * if that is nothing.
     */
    public BlockShape tile(Object chunk, LiveWorld world, int x, int y, int z, Object state) {
        return server.tile(chunk, world, x, y, z, state);
    }

    private final class Run {
        private final ChunkArea area;
        private final Runnable step;
        private final GenesisHandles.Maker maker;
        private final int features = server.getSteps() - 1;
        private final int[] margins = margins();

        private final Map<Long, Object> chunks = new HashMap<>();
        private final Map<Long, Object> holders = new HashMap<>();

        Run(LiveWorld world, ChunkArea area, Runnable step) {
            this.area = area;
            this.step = step;
            maker = server.makerFor(world);
        }

        Map<Long, Object> finish(Map<Long, List<SectionShadow>> live) {
            layOut();
            List<Long> todo = area.wider(margins[features]).chunks();
            for (int step = 0; step < features; step++) {
                shape(step);
                for (int i = todo.size() * step / features; i < todo.size() * (step + 1) / features; i++) this.step.run();
            }
            if (live.isEmpty()) for (long chunk : todo) make(features, chunk, Map.of());
            else decorateLike(live, todo);
            Map<Long, Object> made = new HashMap<>();
            for (long chunk : area.chunks()) made.put(chunk, chunks.get(chunk));
            return made;
        }

        // How far around the area each step must reach: features of the neighbors write into it too
        private int[] margins() {
            int[] margins = new int[features + 1];
            margins[features] = FEATURES_REACH;
            for (int step = features; step >= 0; step--) for (int earlier = 0; earlier < step; earlier++) {
                margins[earlier] = Math.max(margins[earlier], margins[step] + server.radius(step, earlier));
            }
            return margins;
        }

        private void layOut() {
            int looksAt = 0;
            for (int step = 0; step <= features; step++) looksAt = Math.max(looksAt, server.reach(step));
            for (long chunk : area.wider(margins[0] + looksAt).chunks()) {
                Object empty = empty(chunk);
                chunks.put(chunk, empty);
                holders.put(chunk, holder(chunk, empty));
            }
        }

        // Everything before features writes into its own chunk alone, so any order will do
        private void shape(int step) {
            Together.WORKERS.all(area.wider(margins[step]).chunks(), chunk -> {
                make(step, chunk, Map.of());
                return true;
            });
        }

        private void decorateLike(Map<Long, List<SectionShadow>> live, List<Long> todo) {
            Rehearsal.Stage stage = new Rehearsal.Stage() {
                @Override
                public Object copyOf(long chunk) {
                    Object copy = empty(chunk);
                    parts.copyStructures(chunks.get(chunk), copy);
                    return copy;
                }

                @Override
                public void decorate(long chunk, Map<Long, Object> instead) {
                    make(features, chunk, instead);
                }
            };
            Rehearsal rehearsal = new Rehearsal(parts, chunks, stage);
            new FeatureOrder(rehearsal, new Evidence(handles, rehearsal, live), stage, step).run(todo);
        }

        private void make(int step, long chunk, Map<Long, Object> instead) {
            maker.make(
                    step,
                    AreaChunks.xOf(chunk),
                    AreaChunks.zOf(chunk),
                    instead.getOrDefault(chunk, chunks.get(chunk)),
                    (x, z) -> {
                        long at = AreaChunks.key(x, z);
                        Object other = instead.get(at);
                        return other == null ? holders.get(at) : holder(at, other);
                    }
            );
        }

        private Object empty(long chunk) {
            return maker.empty(AreaChunks.xOf(chunk), AreaChunks.zOf(chunk));
        }

        private Object holder(long at, Object chunk) {
            return maker.holder(AreaChunks.xOf(at), AreaChunks.zOf(at), chunk);
        }
    }
}
