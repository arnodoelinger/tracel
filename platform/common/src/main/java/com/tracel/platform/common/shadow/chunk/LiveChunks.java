package com.tracel.platform.common.shadow.chunk;

import com.tracel.platform.common.shadow.Together;
import com.tracel.platform.common.tick.TickGovernor;
import com.tracel.platform.common.rollback.world.LiveWorld;
import com.tracel.platform.common.rollback.world.LiveWorldKt;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Chunks of the world itself, for a thread that may wait for them.
 */
public final class LiveChunks {
    private static final int ATTEMPTS = 3;

    private final TickGovernor governor;
    private final SectionHandles handles;

    public LiveChunks(TickGovernor governor, SectionHandles handles) {
        this.governor = governor;
        this.handles = handles;
    }

    /**
     * The chunk at {@code x}, {@code z}, loaded if it has to be; {@code null} for
     * one that was never made.
     */
    public Object load(LiveWorld world, int x, int z) {
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            Answer answer = Together.await(world.loadMade(x, z)
                    .thenApply(made -> new Answer(made, handles.chunk(world.getLevel(), x, z))));
            if (!answer.made) return null;
            if (answer.chunk != null) return answer.chunk;
        }
        throw new IllegalStateException("Chunk " + x + ", " + z + " of " + LiveWorldKt.idOf(world) + " does not stay loaded.");
    }

    /**
     * A copy of its blocks, section by section; {@code null} for a chunk that was never made.
     */
    public List<SectionShadow> copyOf(LiveWorld world, long at) {
        int x = AreaChunks.xOf(at);
        int z = AreaChunks.zOf(at);
        Object chunk = load(world, x, z);
        return chunk == null ? null : inTicks(world, x, z, () -> SectionShadow.allOf(handles, chunk));
    }

    /**
     * Asks {@code work} on the thread that ticks the chunk, again every tick with room
     * for it for as long as the answer is {@code null}.
     */
    public <T> T inTicks(LiveWorld world, int x, int z, Supplier<T> work) {
        CompletableFuture<T> done = new CompletableFuture<>();
        governor.whenRoom(LiveWorldKt.idOf(world), x, z, () -> {
            try {
                T answer = work.get();
                if (answer != null) done.complete(answer);
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
            return done.isDone();
        });
        return Together.await(done);
    }

    private record Answer(boolean made, Object chunk) { }
}
