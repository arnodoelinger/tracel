package com.tracel.platform.common.rollback.paste.bridge;

import com.tracel.platform.common.server.classes.ServerClass;
import com.tracel.platform.common.server.classes.ServerMethod;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.function.Predicate;

/**
 * Chunk and chunk section handles: lookup, raw state reads and writes.
 */
public final class ChunkHandles {
    public static final MethodHandle GET_CHUNK;
    public static final MethodHandle GET_POS;
    public static final MethodHandle GET_SECTIONS;
    public static final MethodHandle GET_MIN_Y;
    public static final MethodHandle MARK_UNSAVED;
    public static final MethodHandle GET_STATE;
    public static final MethodHandle SET_STATE;

    /**
     * {@code null} on a server without the section probe.
     */
    public static final MethodHandle MAYBE_HAS;

    static {
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();

            Class<?> serverLevel = ServerClass.SERVER_LEVEL.load();
            Class<?> chunkAccess = ServerClass.CHUNK_ACCESS.load();
            Class<?> levelChunk = ServerClass.LEVEL_CHUNK.load();
            Class<?> section = ServerClass.SECTION.load();
            Class<?> blockState = ServerClass.BLOCK_STATE.load();
            Class<?> chunkPos = ServerClass.CHUNK_POS.load();

            // The game itself has the same under another name, with the chunk source
            MethodHandle loaded = Lookups.optional(
                    lookup,
                    serverLevel,
                    ServerMethod.GET_CHUNK_IF_LOADED.getId(),
                    MethodType.methodType(levelChunk, int.class, int.class)
            );
            GET_CHUNK = loaded != null ? loaded : MethodHandles.filterArguments(
                    Lookups.virtual(
                            lookup,
                            ServerClass.CHUNK_SOURCE.load(),
                            ServerMethod.GET_CHUNK_NOW.getId(),
                            MethodType.methodType(levelChunk, int.class, int.class)
                    ),
                    0,
                    LevelHandles.GET_CHUNK_SOURCE
            );
            GET_POS = Lookups.virtual(
                    lookup,
                    chunkAccess,
                    ServerMethod.GET_POS.getId(),
                    MethodType.methodType(chunkPos));
            GET_SECTIONS = Lookups.virtual(
                    lookup,
                    chunkAccess,
                    ServerMethod.GET_SECTIONS.getId(),
                    MethodType.methodType(section.arrayType()));
            GET_MIN_Y = Lookups.virtual(
                    lookup,
                    chunkAccess,
                    ServerMethod.GET_MIN_Y.getId(),
                    MethodType.methodType(int.class));
            MARK_UNSAVED = Lookups.virtual(
                    lookup,
                    levelChunk,
                    ServerMethod.MARK_UNSAVED.getId(),
                    MethodType.methodType(void.class));
            GET_STATE = Lookups.virtual(
                    lookup,
                    section,
                    ServerMethod.GET_BLOCK_STATE.getId(),
                    MethodType.methodType(blockState, int.class, int.class, int.class));
            SET_STATE = Lookups.virtual(
                    lookup,
                    section,
                    ServerMethod.SET_BLOCK_STATE.getId(),
                    MethodType.methodType(blockState, int.class, int.class, int.class, blockState, boolean.class));

            MAYBE_HAS = Lookups.optional(
                    lookup,
                    section,
                    ServerMethod.MAYBE_HAS.getId(),
                    MethodType.methodType(boolean.class, Predicate.class)
            );
        } catch (Throwable failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    static void load() { }

    private ChunkHandles() { }
}
