package com.tracel.platform.paper.bukkit.shadow;

import com.tracel.platform.paper.bukkit.shadow.chunk.AreaChunks;
import com.tracel.platform.paper.bukkit.shadow.chunk.Cells;
import com.tracel.platform.paper.bukkit.shadow.chunk.ChunkArea;
import com.tracel.platform.paper.bukkit.shadow.chunk.ChunkComparison;
import com.tracel.platform.paper.bukkit.shadow.chunk.LiveChunks;
import com.tracel.platform.paper.bukkit.shadow.chunk.SectionHandles;
import com.tracel.platform.paper.bukkit.shadow.genesis.Genesis;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

/**
 * Looks for blocks somebody changed in a chunk before plugin was here.
 */
public final class ChunkAudit {
    private final SectionHandles handles;
    private final Genesis genesis;
    private final LiveChunks live;

    public ChunkAudit(SectionHandles handles, Genesis genesis, LiveChunks live) {
        this.handles = handles;
        this.genesis = genesis;
        this.live = live;
    }

    /**
     * A block that generation left as {@code was}.
     */
    public record Find(int x, int y, int z, String was, String now) { }

    /**
     * What is found in each of {@code chunks}, by key; one that could not be read this
     * time is left out.
     *
     * <p>Takes its time.
     */
    public Map<Long, List<Find>> look(World world, Collection<Long> chunks) {
        Map<Long, Object> made = genesis.make(world, ChunkArea.around(chunks));
        Map<Long, List<Find>> found = new HashMap<>();
        for (long chunk : chunks) {
            List<Find> finds = look(world, chunk, made.get(chunk));
            if (finds != null) found.put(chunk, finds);
        }
        return found;
    }

    private List<Find> look(World world, long chunk, Object made) {
        int x = AreaChunks.xOf(chunk);
        int z = AreaChunks.zOf(chunk);
        try {
            Object stands = live.load(world, x, z);
            if (stands == null) return List.of(); // Never made means never touched
            List<Find> finds = new ArrayList<>();
            ChunkComparison comparison = new ChunkComparison(handles, made, stands);
            return live.inTicks(world, x, z, () -> comparison.goOn((cell, was, now) -> {
                if (handles.block(was) == handles.block(now)) return;
                Find find = new Find(
                        Cells.xOf(x, cell),
                        Cells.yOf(cell),
                        Cells.zOf(z, cell),
                        handles.name(was),
                        handles.name(now)
                );
                if (!NaturalDrift.isLikely(find.was, find.now)) finds.add(find);
            }) ? finds : null);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }
}
