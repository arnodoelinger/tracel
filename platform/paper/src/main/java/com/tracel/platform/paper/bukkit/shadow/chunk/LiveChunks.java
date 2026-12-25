package com.tracel.platform.paper.bukkit.shadow.chunk;

import com.tracel.platform.paper.bukkit.shadow.Together;
import com.tracel.engine.model.world.WorldId;
import com.tracel.platform.common.tick.TickGovernor;
import org.bukkit.World;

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
    public Object load(World world, int x, int z) {
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            Answer answer = Together.await(world.getChunkAtAsync(x, z, false)
                    .thenApply(chunk -> new Answer(chunk != null, handles.chunk(world, x, z))));
            if (!answer.made) return null;
            if (answer.chunk != null) return answer.chunk;
        }
        throw new IllegalStateException("Chunk " + x + ", " + z + " of " + world.getName() + " does not stay loaded.");
    }

    /**
     * A copy of its blocks, section by section; {@code null} for a chunk that was never made.
     */
    public List<SectionShadow> copyOf(World world, long at) {
        int x = AreaChunks.xOf(at);
        int z = AreaChunks.zOf(at);
        Object chunk = load(world, x, z);
        return chunk == null ? null : inTicks(world, x, z, () -> SectionShadow.allOf(handles, chunk));
    }

    /**
     * Asks {@code work} on the thread that ticks the chunk, again every tick with room
     * for it for as long as the answer is {@code null}.
     */
    public <T> T inTicks(World world, int x, int z, Supplier<T> work) {
        CompletableFuture<T> done = new CompletableFuture<>();
        governor.whenRoom(new WorldId(world.getUID()), x, z, () -> {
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
