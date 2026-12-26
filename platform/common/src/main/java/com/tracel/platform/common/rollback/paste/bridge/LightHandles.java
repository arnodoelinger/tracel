package com.tracel.platform.common.rollback.paste.bridge;

import com.tracel.platform.common.server.classes.ServerClass;
import com.tracel.platform.common.server.classes.ServerMethod;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Light engine handles.
 */
public final class LightHandles {
    public static final MethodHandle DIFFERS;

    /**
     * Bulk relight of chunks; {@code null} on a server that goes block by block.
     */
    public static final MethodHandle RELIGHT;

    static {
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();

            Class<?> light = ServerClass.LIGHT.load();
            Class<?> lightEngine = ServerClass.LIGHT_ENGINE.load();
            Class<?> blockState = ServerClass.BLOCK_STATE.load();

            DIFFERS = Lookups.statik(
                    lookup,
                    lightEngine,
                    ServerMethod.HAS_DIFFERENT_LIGHT_PROPERTIES.getId(),
                    MethodType.methodType(boolean.class, blockState, blockState)
            );

            MethodHandle relight = Lookups.optional(
                    lookup,
                    light,
                    ServerMethod.STARLIGHT_SERVER_RELIGHT_CHUNKS.getId(),
                    MethodType.methodType(int.class, Collection.class, Consumer.class, IntConsumer.class)
            );
            RELIGHT = relight == null ? null : relight.asType(MethodType.methodType(
                    void.class,
                    Object.class,
                    List.class,
                    Consumer.class,
                    IntConsumer.class
            ));
        } catch (Throwable failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    static void load() { }

    private LightHandles() { }
}
