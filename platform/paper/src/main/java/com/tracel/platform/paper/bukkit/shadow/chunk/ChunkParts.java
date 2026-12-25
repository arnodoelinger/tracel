package com.tracel.platform.paper.bukkit.shadow.chunk;

import com.tracel.platform.paper.bukkit.server.ServerClass;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Everything decorating a chunk may change in it, to be taken aside and put back.
 */
public final class ChunkParts {
    private static final Class<?> ACCESS = ServerClass.CHUNK_ACCESS.load();

    private final SectionHandles handles;
    private final Method copy;
    private final Method status;
    private final Method setStatus;
    private final Field heightmaps;
    private final Method heights;
    private final Method setHeights;
    private final Constructor<?> newHeights;
    private final Field biomes; // null before 26.4
    private final Field tiles;
    private final Field pendingTiles;
    private final Method starts;
    private final Method references;
    private final Method setStarts;
    private final Method setReferences;
    private final Method pieces;

    private final ConcurrentHashMap<Class<?>, List<Field>> fields = new ConcurrentHashMap<>();

    public ChunkParts(SectionHandles handles) throws ReflectiveOperationException {
        Class<?> proto = Class.forName("net.minecraft.world.level.chunk.ProtoChunk");
        Class<?> heightmap = ServerClass.HEIGHTMAP.load();
        Class<?> types = ServerClass.HEIGHTMAP_TYPES.load();
        this.handles = handles;
        copy = ServerClass.SECTION.load().getMethod("copy");
        status = proto.getMethod("getPersistedStatus");
        setStatus = proto.getMethod("setPersistedStatus", status.getReturnType());
        heightmaps = Reach.open(ACCESS, "heightmaps");
        heights = heightmap.getMethod("getRawData");
        setHeights = heightmap.getMethod("setRawData", ACCESS, types, long[].class);
        newHeights = heightmap.getConstructor(ACCESS, types);
        biomes = openIfThere(proto, "noiseBiomeChunk");
        tiles = Reach.open(ACCESS, "blockEntities");
        pendingTiles = Reach.open(ACCESS, "pendingBlockEntities");
        starts = ACCESS.getMethod("getAllStarts");
        references = ACCESS.getMethod("getAllReferences");
        setStarts = ACCESS.getMethod("setAllStarts", Map.class);
        setReferences = ACCESS.getMethod("setAllReferences", Map.class);
        pieces = Class.forName("net.minecraft.world.level.levelgen.structure.StructureStart").getMethod("getPieces");
    }

    /**
     * How {@code chunk} is now. Holds as long as the sections in the chunk are
     * not written to. See {@link #detach}.
     */
    public Parts of(Object chunk) {
        return of(chunk, null);
    }

    /**
     * {@link #of(Object)}, sharing with {@code before} the sections that are
     * still the same.
     */
    public Parts of(Object chunk, Parts before) {
        Object[] sections = handles.sections(chunk).clone();
        if (before != null) for (int y = 0; y < sections.length; y++) {
            Object old = before.sections[y];
            if (old != null && sections[y] != null && Arrays.equals(raw(old), raw(sections[y]))) sections[y] = old;
        }
        Map<Object, long[]> heights = new HashMap<>();
        mapOf(heightmaps, chunk).forEach((type, map) -> heights.put(type, ((long[]) Reach.call(this.heights, map)).clone()));
        return new Parts(
                Reach.call(status, chunk),
                biomes == null ? null : Reach.get(biomes, chunk),
                sections,
                heights,
                new HashMap<>(mapOf(tiles, chunk)),
                new HashMap<>(mapOf(pendingTiles, chunk))
        );
    }

    /**
     * Puts copies in place of the sections of {@code chunk}, so that writing to it
     * leaves the old ones alone.
     */
    public void detach(Object chunk) {
        Object[] sections = handles.sections(chunk);
        for (int y = 0; y < sections.length; y++) {
            if (sections[y] != null) sections[y] = Reach.call(copy, sections[y]);
        }
    }

    /**
     * Makes {@code chunk}, or a copy of it, what it was when {@code parts} were taken.
     */
    public void put(Object chunk, Parts parts) {
        Reach.call(setStatus, chunk, parts.status);
        if (biomes != null) Reach.set(biomes, chunk, parts.biomes);
        System.arraycopy(parts.sections, 0, handles.sections(chunk), 0, parts.sections.length);
        Map<Object, Object> maps = mapOf(heightmaps, chunk);
        maps.keySet().retainAll(parts.heightmaps.keySet());
        parts.heightmaps.forEach((type, raw) -> {
            Object map = maps.computeIfAbsent(type, it -> Reach.make(newHeights, chunk, it));
            Reach.call(setHeights, map, chunk, type, raw);
        });
        refill(mapOf(tiles, chunk), parts.tiles);
        refill(mapOf(pendingTiles, chunk), parts.pendingTiles);
    }

    /**
     * Tells {@code copy} of the structures in and around {@code chunk}.
     */
    public void copyStructures(Object chunk, Object copy) {
        Reach.call(setStarts, copy, Reach.call(starts, chunk));
        Reach.call(setReferences, copy, Reach.call(references, chunk));
    }

    /**
     * The pieces of every structure that reaches into {@code chunk};
     * {@code startsIn} gives the chunk a structure starts in.
     */
    public List<Object> piecesIn(Object chunk, ChunkAt startsIn) {
        List<Object> found = new ArrayList<>();
        ((Map<?, ?>) Reach.call(references, chunk)).forEach((structure, from) -> {
            for (Object each : (Collection<?>) from) {
                long at = (Long) each;
                Object home = startsIn.at((int) at, (int) (at >> 32));
                Object start = home == null ? null : ((Map<?, ?>) Reach.call(starts, home)).get(structure);
                if (start != null) found.addAll((Collection<?>) Reach.call(pieces, start));
            }
        });
        return found;
    }

    /**
     * Remembers {@code pieces}, some of which note in themselves what they have
     * already built; the result puts them back.
     */
    public Runnable remember(List<Object> pieces) {
        List<Saved> saved = new ArrayList<>();
        for (Object piece : pieces) {
            save(piece, saved);
            for (Field field : fieldsOf(piece.getClass())) {
                if (field.getName().equals("boundingBox")) save(Reach.get(field, piece), saved);
            }
        }
        return () -> saved.forEach(it -> Reach.set(it.field, it.owner, it.value));
    }

    private void save(Object owner, List<Saved> saved) {
        for (Field field : fieldsOf(owner.getClass())) saved.add(new Saved(field, owner, Reach.get(field, owner)));
    }

    // Those that can change
    private List<Field> fieldsOf(Class<?> type) {
        return fields.computeIfAbsent(type, it -> {
            List<Field> own = new ArrayList<>();
            for (Class<?> at = it; at != Object.class; at = at.getSuperclass()) {
                for (Field field : at.getDeclaredFields()) {
                    if ((field.getModifiers() & (Modifier.STATIC | Modifier.FINAL)) != 0) continue;
                    field.setAccessible(true);
                    own.add(field);
                }
            }
            return own;
        });
    }

    private long[] raw(Object section) {
        return handles.raw(handles.storage(handles.data(section)));
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> mapOf(Field field, Object chunk) {
        return (Map<Object, Object>) Reach.get(field, chunk);
    }

    private static void refill(Map<Object, Object> map, Map<Object, Object> from) {
        map.clear();
        map.putAll(from);
    }

    private static Field openIfThere(Class<?> owner, String name) {
        try {
            return Reach.open(owner, name);
        } catch (NoSuchFieldException missing) {
            return null;
        }
    }

    private record Saved(Field field, Object owner, Object value) { }

    public record Parts(
            Object status,
            Object biomes,
            Object[] sections,
            Map<Object, long[]> heightmaps,
            Map<Object, Object> tiles,
            Map<Object, Object> pendingTiles
    ) { }
}
