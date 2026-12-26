package com.tracel.platform.common.rollback.paste.bridge;

import com.tracel.platform.common.server.classes.ServerClass;
import com.tracel.platform.common.server.classes.ServerMethod;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Block state handles: questions about a state.
 */
public final class StateHandles {
    public static final MethodHandle IS_AIR;
    public static final MethodHandle HAS_BLOCK_ENTITY;
    public static final MethodHandle HAS_POI;
    static {
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();

            Class<?> blockState = ServerClass.BLOCK_STATE.load();
            Class<?> stateBase = ServerClass.STATE_BASE.load();
            Class<?> poiTypes = ServerClass.POI_TYPES.load();

            MethodType question = MethodType.methodType(boolean.class);
            IS_AIR = Lookups.virtual(
                    lookup,
                    stateBase,
                    ServerMethod.IS_AIR.getId(),
                    question
            );
            HAS_BLOCK_ENTITY = Lookups.virtual(
                    lookup,
                    stateBase,
                    ServerMethod.HAS_BLOCK_ENTITY.getId(),
                    question
            );
            HAS_POI = Lookups.statik(
                    lookup,
                    poiTypes,
                    ServerMethod.HAS_POI.getId(),
                    MethodType.methodType(boolean.class, blockState)
            );
        } catch (Throwable failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    static void load() { }

    private StateHandles() { }
}
