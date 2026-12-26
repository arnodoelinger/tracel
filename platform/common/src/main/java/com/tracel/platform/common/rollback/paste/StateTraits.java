package com.tracel.platform.common.rollback.paste;

import com.tracel.platform.common.rollback.block.BlockTrait;
import com.tracel.platform.common.rollback.block.BlockTraitKt;
import com.tracel.platform.common.rollback.paste.bridge.HeightmapHandles;
import com.tracel.platform.common.rollback.paste.bridge.PoiHandles;
import com.tracel.platform.common.rollback.paste.bridge.SectionHandles;
import com.tracel.platform.common.rollback.paste.bridge.StateHandles;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/**
 * What a server block state is, asked once per distinct state and remembered.
 * <p>
 * States are interned by the server, so identity is the key everywhere.
 */
public final class StateTraits {
    public static final int AIR = 1;
    static final int ENTITY = 2;
    public static final int POI = 4;
    public static final int MOTION = 8;
    public static final int TREE = 9;
    public static final int NO_LEAVES = 16;
    public static final int OCEAN = 32;
    public static final int SURFACE = 64;
    public static final int PLAIN = 128;
    static final int PERSISTENT = 256;

    private static final Pattern DISTANCE = Pattern.compile("\\bdistance=(\\d+)");

    private final Fuse fuse;
    private final PasteWorld world;

    private final IdentityHashMap<Object, Integer> bits = new IdentityHashMap<>();
    private final IdentityHashMap<Object, String> strings = new IdentityHashMap<>();
    private final IdentityHashMap<Object, Set<BlockTrait>> kinds = new IdentityHashMap<>();
    private final HashMap<String, Object> states = new HashMap<>();

    public StateTraits(PasteWorld world, Fuse fuse) {
        this.world = world;
        this.fuse = fuse;
    }

    /**
     * The {@code AIR}..{@code SURFACE} bits of a non-null {@code state}.
     */
    public int of(Object state) throws Throwable {
        Integer cached = bits.get(state);
        if (cached != null) return cached;
        int value = 0;
        if ((boolean) StateHandles.IS_AIR.invokeExact(state)) value |= AIR;
        if ((boolean) StateHandles.HAS_BLOCK_ENTITY.invokeExact(state)) value |= ENTITY;
        if ((boolean) StateHandles.HAS_POI.invokeExact(state)) value |= POI;
        if (HeightmapHandles.MOTION_TEST.test(state)) value |= MOTION;
        if (HeightmapHandles.NO_LEAVES_TEST.test(state)) value |= NO_LEAVES;
        if (HeightmapHandles.OCEAN_TEST.test(state)) value |= OCEAN;
        if (HeightmapHandles.SURFACE_TEST.test(state)) value |= SURFACE;
        if ((value & (ENTITY | POI)) == 0 && SectionHandles.READY && quiet(state)) value |= PLAIN;
        value |= tree(state);
        bits.put(state, value);
        return value;
    }

    /**
     * The server state written as {@code data}, or {@code null} when there is none.
     */
    Object stateOf(String data) {
        if (data == null || fuse.dead) return null;
        Object cached = states.get(data);
        if (cached != null) return cached;
        Object state = world.stateOf(data);
        if (state != null) states.put(data, state);
        return state;
    }

    /**
     * Whether a write of {@code state} concerns its section and nobody else.
     */
    boolean sectionOnly(Object state) {
        if (state == null || fuse.dead || !SectionHandles.READY) return false;
        try {
            return (of(state) & (PoiHandles.READY ? ENTITY : ENTITY | POI)) == 0;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return false;
        }
    }

    boolean isAir(Object state) {
        if (state == null) return false;
        try {
            return (of(state) & AIR) != 0;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return false;
        }
    }

    boolean hasBlockEntity(Object state) {
        if (state == null) return false;
        try {
            return (of(state) & ENTITY) != 0;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return true;
        }
    }

    /**
     * What {@code state} is to a restore.
     */
    public Set<BlockTrait> kinds(Object state) {
        if (state == null) return Set.of();
        Set<BlockTrait> cached = kinds.get(state);
        if (cached != null) return cached;
        Set<BlockTrait> found = BlockTraitKt.traitsOf(asString(state));
        kinds.put(state, found);
        return found;
    }

    int logDistance(Object state) {
        try {
            return (of(state) >> TREE) - 1;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return -1;
        }
    }

    boolean persistentLeaves(Object state) {
        try {
            return (of(state) & PERSISTENT) != 0;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return false;
        }
    }

    String asString(Object state) {
        if (state == null) return "";
        String cached = strings.get(state);
        if (cached != null) return cached;
        String value = world.textOf(state);
        strings.put(state, value);
        return value;
    }

    private static boolean quiet(Object state) throws Throwable {
        Object fluid = SectionHandles.FLUID.invokeExact(state);
        return (boolean) SectionHandles.NO_FLUID.invokeExact(fluid)
                && !(boolean) SectionHandles.TICKS.invokeExact(state)
                && !special(state);
    }

    private static boolean special(Object state) throws Throwable {
        return SectionHandles.SPECIAL != null && (boolean) SectionHandles.SPECIAL.invokeExact(state);
    }

    private int tree(Object state) {
        Set<BlockTrait> kinds = kinds(state);
        if (kinds.contains(BlockTrait.LOG)) return 1 << TREE;
        if (!kinds.contains(BlockTrait.LEAVES)) return 0;
        String text = asString(state);
        Matcher distance = DISTANCE.matcher(text);
        if (!distance.find()) return 0;
        return Integer.parseInt(distance.group(1)) + 1 << TREE | (text.contains("persistent=true") ? PERSISTENT : 0);
    }
}
