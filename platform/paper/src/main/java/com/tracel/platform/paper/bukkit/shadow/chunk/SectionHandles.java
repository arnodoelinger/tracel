package com.tracel.platform.paper.bukkit.shadow.chunk;

import com.tracel.platform.paper.bukkit.server.ServerClass;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loaded chunk's sections.
 */
public final class SectionHandles {
    private final Method worldHandle = ServerClass.CRAFT_WORLD.load().getMethod("getHandle");
    private final Method chunkIfLoaded = ServerClass.SERVER_LEVEL.load().getMethod("getChunkIfLoaded", int.class, int.class);
    private final Method sections = ServerClass.CHUNK_ACCESS.load().getMethod("getSections");
    private final Method minSectionY = ServerClass.CHUNK_ACCESS.load().getMethod("getMinSectionY");
    private final Method states = ServerClass.SECTION.load().getMethod("getStates");
    private final Field data = ServerClass.CONTAINER.load().getField("data");
    private final Method storage = ServerClass.CONTAINER_DATA.load().getMethod("storage");
    private final Method palette = ServerClass.CONTAINER_DATA.load().getMethod("palette");
    private final Method raw = ServerClass.BIT_STORAGE.load().getMethod("getRaw");
    private final Method bits = ServerClass.BIT_STORAGE.load().getMethod("getBits");
    private final Method valueFor = ServerClass.PALETTE.load().getMethod("valueFor", int.class);
    private final Method block = ServerClass.STATE_BASE.load().getMethod("getBlock");
    private final Method createData =
            ServerClass.CRAFT_DATA.load().getMethod("createData", ServerClass.BLOCK_STATE.load());

    private final ConcurrentHashMap<Object, Object> blocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Object, String> names = new ConcurrentHashMap<>();

    public SectionHandles() throws ReflectiveOperationException { }

    public Object chunk(World world, int x, int z) {
        return Reach.call(chunkIfLoaded, Reach.call(worldHandle, world), x, z);
    }

    public Object[] sections(Object chunk) {
        return (Object[]) Reach.call(sections, chunk);
    }

    public int minSectionY(Object chunk) {
        return (int) Reach.call(minSectionY, chunk);
    }

    public Object block(Object state) {
        return blocks.computeIfAbsent(state, it -> Reach.call(block, it));
    }

    public String name(Object state) {
        return names.computeIfAbsent(state, it -> ((BlockData) Reach.call(createData, null, it)).getAsString());
    }

    Object data(Object section) {
        return Reach.get(data, Reach.call(states, section));
    }

    Object storage(Object data) {
        return Reach.call(storage, data);
    }

    Object palette(Object data) {
        return Reach.call(palette, data);
    }

    long[] raw(Object storage) {
        return (long[]) Reach.call(raw, storage);
    }

    int bits(Object storage) {
        return (int) Reach.call(bits, storage);
    }

    public Object state(Object palette, int id) {
        return Reach.call(valueFor, palette, id);
    }
}
