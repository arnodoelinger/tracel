package com.tracel.platform.common.shadow.origin;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.tracel.engine.rollback.job.RollbackTracker;
import com.tracel.engine.model.world.LookupRegion;
import com.tracel.engine.rollback.origin.OriginTile;
import com.tracel.platform.common.shadow.Together;
import com.tracel.platform.common.shadow.chunk.AreaChunks;
import com.tracel.platform.common.shadow.chunk.ChunkArea;
import com.tracel.platform.common.shadow.chunk.ChunkComparison;
import com.tracel.platform.common.shadow.chunk.LiveChunks;
import com.tracel.platform.common.shadow.chunk.SectionHandles;
import com.tracel.platform.common.shadow.chunk.SectionShadow;
import com.tracel.platform.common.shadow.chunk.WorldChunks;
import com.tracel.platform.common.shadow.genesis.Genesis;
import com.tracel.platform.common.rollback.world.LiveWorld;
import com.tracel.platform.common.rollback.world.LiveWorldKt;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/**
 * What the world holds that it was not made with.
 */
public final class OriginSearch {
    private static final int AT_ONCE = 4;
    private static final int KEPT_CHUNKS = 512;

    // In chunks. The surroundings of each piece are made as well, so what fits into one is not cut
    private static final int UNCUT = 16;
    private static final int PIECE_SHIFT = 3;
    private static final int AROUND = 2;

    private final SectionHandles handles;
    private final Genesis genesis;
    private final LiveChunks live;

    // A preview is mostly followed by the rollback itself
    private final Cache<Place, Map<Long, Object>> recent =
            Caffeine.newBuilder().expireAfterAccess(Duration.ofMinutes(5)).build();

    public OriginSearch(SectionHandles handles, Genesis genesis, LiveChunks live) {
        this.handles = handles;
        this.genesis = genesis;
        this.live = live;
    }

    /**
     * The changes in {@code region} of {@code worlds}, or in all of them without one. Takes its time;
     * {@code tracker} knows how much of it.
     */
    public List<OriginTile> changesIn(Collection<LiveWorld> worlds, LookupRegion region, RollbackTracker tracker) {
        List<Piece> pieces = new ArrayList<>();
        for (LiveWorld world : worlds) {
            for (List<Long> chunks : cut(WorldChunks.of(world, reachOf(region)))) pieces.add(new Piece(world, chunks));
        }
        boolean isKept = pieces.stream().mapToInt(it -> it.chunks.size()).sum() <= KEPT_CHUNKS;
        // One request at a time is enough to remember
        if (isKept) recent.asMap().keySet().retainAll(pieces.stream().map(Piece::place).toList());

        tracker.expect(pieces.stream().mapToLong(it -> Genesis.stepsOf(it.place.area) + it.chunks.size()).sum());
        Semaphore lanes = new Semaphore(AT_ONCE);
        List<Compared> compared = Together.WAITERS.all(pieces, piece -> {
            lanes.acquireUninterruptibly();
            try {
                return compare(piece, region, isKept, tracker);
            } finally {
                lanes.release();
            }
        }).stream().flatMap(List::stream).toList();
        List<OriginTile> tiles = compared.stream().map(Compared::tile).toList();
        return region == null ? tiles : withWholeTrees(region, compared, tiles);
    }

    // Trees on the edge may reach a chunk further
    private static ChunkArea reachOf(LookupRegion region) {
        if (region == null) return null;
        return new ChunkArea(region.getMinTileX(), region.getMinTileZ(), region.getMaxTileX(), region.getMaxTileZ()).wider(1);
    }

    private static Collection<List<Long>> cut(Set<Long> chunks) {
        if (chunks.isEmpty()) return List.of();
        if (ChunkArea.around(chunks).length() <= UNCUT) return List.of(List.copyOf(chunks));
        Map<Long, List<Long>> pieces = new HashMap<>();
        for (long chunk : chunks) {
            long piece = AreaChunks.key(AreaChunks.xOf(chunk) >> PIECE_SHIFT, AreaChunks.zOf(chunk) >> PIECE_SHIFT);
            pieces.computeIfAbsent(piece, it -> new ArrayList<>()).add(chunk);
        }
        return pieces.values();
    }

    private List<Compared> compare(Piece piece, LookupRegion region, boolean isKept, RollbackTracker tracker) {
        Map<Long, Object> known = recent.getIfPresent(piece.place());
        Map<Long, Object> made = known == null ? make(piece.place(), piece.world, tracker) : known;
        if (known != null) tracker.advance(Genesis.stepsOf(piece.place.area));
        if (isKept) recent.put(piece.place(), made);
        return Together.WAITERS.all(piece.chunks, chunk -> {
            Compared compared = compare(piece.world, region, chunk, made.get(chunk));
            tracker.advance(1);
            return compared;
        }).stream().filter(Objects::nonNull).toList();
    }

    private Map<Long, Object> make(Place place, LiveWorld world, RollbackTracker tracker) {
        List<Long> near = place.area.wider(AROUND).chunks();
        List<List<SectionShadow>> copies = Together.WAITERS.all(near, chunk -> live.copyOf(world, chunk));
        Map<Long, List<SectionShadow>> now = new HashMap<>();
        for (int i = 0; i < near.size(); i++) if (copies.get(i) != null) now.put(near.get(i), copies.get(i));
        return genesis.make(world, place.area, now, () -> tracker.advance(1));
    }

    // Null for a chunk that was never made
    private Compared compare(LiveWorld world, LookupRegion region, long chunk, Object made) {
        int x = AreaChunks.xOf(chunk);
        int z = AreaChunks.zOf(chunk);
        Object stands = live.load(world, x, z);
        if (stands == null) return null;

        Grove then = null;
        Grove now = null;
        if (region != null) {
            int lowest = handles.minSectionY(made);
            List<SectionShadow> sections = live.inTicks(world, x, z, () -> SectionShadow.allOf(handles, stands));
            then = Together.WORKERS.one(() ->
                    WholeTrees.groveOf(region, chunk, lowest, SectionShadow.allOf(handles, made), handles));
            now = Together.WORKERS.one(() -> WholeTrees.groveOf(region, chunk, lowest, sections, handles));
        }

        ChunkComparison comparison = new ChunkComparison(handles, made, stands);
        OriginChunk changes = new OriginChunk(handles, genesis, world, region, chunk, made);
        OriginTile tile = live.inTicks(world, x, z, () -> comparison.goOn(changes) ? changes.tile() : null);
        return new Compared(tile, then, now);
    }

    private static List<OriginTile> withWholeTrees(LookupRegion region, List<Compared> compared, List<OriginTile> tiles) {
        Grove then = new Grove();
        Grove now = new Grove();
        for (Compared each : compared) {
            then.putAll(each.then);
            now.putAll(each.now);
        }
        return Together.WORKERS.one(() -> new WholeTrees(region, then, now).of(tiles));
    }

    private record Place(UUID world, ChunkArea area) { }

    private record Piece(LiveWorld world, List<Long> chunks, Place place) {
        Piece(LiveWorld world, List<Long> chunks) {
            this(world, chunks, new Place(LiveWorldKt.idOf(world).getUuid(), ChunkArea.around(chunks)));
        }
    }

    // The groves only when there is a region with an edge
    private record Compared(OriginTile tile, Grove then, Grove now) { }
}
