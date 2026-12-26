package com.tracel.platform.common.shadow.chunk;

import com.tracel.platform.common.server.classes.ServerClass;
import com.tracel.platform.common.rollback.paste.bridge.ChunkHandles;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loaded chunk's sections.
 */
public final class SectionHandles {
    private final Method sections = ServerClass.CHUNK_ACCESS.load().getMethod("getSections");
    private final Method minSectionY = ServerClass.CHUNK_ACCESS.load().getMethod("getMinSectionY");
    private final Method states = ServerClass.SECTION.load().getMethod("getStates");
    private final Field data = Reach.open(ServerClass.CONTAINER.load(), "data");
    private final Method storage = Reach.method(ServerClass.CONTAINER_DATA.load(), "storage");
    private final Method palette = Reach.method(ServerClass.CONTAINER_DATA.load(), "palette");
    private final Method raw = ServerClass.BIT_STORAGE.load().getMethod("getRaw");
    private final Method bits = ServerClass.BIT_STORAGE.load().getMethod("getBits");
    private final Method valueFor = ServerClass.PALETTE.load().getMethod("valueFor", int.class);
    private final Method block = ServerClass.STATE_BASE.load().getMethod("getBlock");
    private final Method serialize =
            ServerClass.BLOCK_STATE_PARSER.load().getMethod("serialize", ServerClass.BLOCK_STATE.load());

    private final ConcurrentHashMap<Object, Object> blocks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Object, String> names = new ConcurrentHashMap<>();

    public SectionHandles() throws ReflectiveOperationException { }

    /**
     * The chunk at {@code x}, {@code z} of {@code level}, {@code null} for one that is not loaded.
     */
    public Object chunk(Object level, int x, int z) {
        try {
            return (Object) ChunkHandles.GET_CHUNK.invokeExact(level, x, z);
        } catch (Throwable failure) {
            throw failure instanceof RuntimeException known ? known : new IllegalStateException(failure);
        }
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
        return names.computeIfAbsent(state, it -> (String) Reach.call(serialize, null, it));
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
