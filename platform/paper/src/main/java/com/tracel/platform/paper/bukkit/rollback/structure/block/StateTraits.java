package com.tracel.platform.paper.bukkit.rollback.structure.block;

import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.HeightmapHandles;
import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.PoiHandles;
import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.SectionHandles;
import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.StateHandles;
import org.bukkit.Material;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Leaves;

import java.util.IdentityHashMap;

import static com.tracel.platform.paper.cartridges.nature.TreeBlocksKt.isLog;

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

    private final Fuse fuse;

    private final IdentityHashMap<Object, Integer> bits = new IdentityHashMap<>();
    private final IdentityHashMap<Object, BlockData> views = new IdentityHashMap<>();
    private final IdentityHashMap<Object, String> strings = new IdentityHashMap<>();
    private final IdentityHashMap<Object, Material> materials = new IdentityHashMap<>();
    private final IdentityHashMap<BlockData, Object> states = new IdentityHashMap<>();

    public StateTraits(Fuse fuse) {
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
     * `NMS` state of a {@code Bukkit} block data, or {@code null} when
     * {@code data} is null, {@code fuse.dead} is true, or the data is
     * not a server block data.
     */
    Object stateOf(BlockData data) {
        if (data == null || fuse.dead) return null;
        Object cached = states.get(data);
        if (cached != null) return cached;
        try {
            Object state = StateHandles.CRAFT_STATE.invokeExact((Object) data);
            if (state != null) states.put(data, state);
            return state;
        } catch (Throwable failure) {
            return null;
        }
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

    boolean liquid(Object state) {
        if (state == null) return false;
        try {
            return (boolean) StateHandles.LIQUID.invokeExact(state);
        } catch (Throwable failure) {
            fuse.trip(failure);
            return false;
        }
    }

    boolean canReplace(Object state) {
        if (state == null) return false;
        try {
            return (boolean) StateHandles.CAN_REPLACE.invokeExact(state);
        } catch (Throwable failure) {
            fuse.trip(failure);
            return false;
        }
    }

    public Material material(Object state) {
        if (state == null) return Material.AIR;
        Material cached = materials.get(state);
        if (cached != null) return cached;
        try {
            Material value = (Material) StateHandles.MATERIAL.invokeExact(state);
            Material resolved = value != null ? value : Material.AIR;
            materials.put(state, resolved);
            return resolved;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return Material.AIR;
        }
    }

    boolean ageable(Object state) {
        BlockData data = viewOrNull(state);
        return data instanceof Ageable;
    }

    boolean waterlogged(Object state) {
        BlockData data = viewOrNull(state);
        return data instanceof Waterlogged logged && logged.isWaterlogged();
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
        BlockData data = viewOrNull(state);
        if (data == null) return "";
        String value = data.getAsString();
        strings.put(state, value);
        return value;
    }

    private static boolean quiet(Object state) throws Throwable {
        Object fluid = SectionHandles.FLUID.invokeExact(state);
        return (boolean) SectionHandles.NO_FLUID.invokeExact(fluid)
                && !(boolean) SectionHandles.TICKS.invokeExact(state)
                && !(boolean) SectionHandles.SPECIAL.invokeExact(state);
    }

    private int tree(Object state) {
        if (isLog(material(state))) return 1 << TREE;
        if (!(viewOrNull(state) instanceof Leaves leaves)) return 0;
        return leaves.getDistance() + 1 << TREE | (leaves.isPersistent() ? PERSISTENT : 0);
    }

    private BlockData viewOrNull(Object state) {
        if (state == null) return null;
        BlockData cached = views.get(state);
        if (cached != null) return cached;
        try {
            BlockData created = (BlockData) StateHandles.CREATE_DATA.invokeExact(state);
            if (created != null) views.put(state, created);
            return created;
        } catch (Throwable failure) {
            fuse.trip(failure);
            return null;
        }
    }
}
