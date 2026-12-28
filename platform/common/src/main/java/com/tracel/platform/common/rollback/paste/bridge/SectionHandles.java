package com.tracel.platform.common.rollback.paste.bridge;

import com.tracel.platform.common.server.classes.ServerClass;
import com.tracel.platform.common.server.classes.ServerField;
import com.tracel.platform.common.server.classes.ServerMethod;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * What a section keeps its blocks in, down to the packed palette IDs.
 *
 * <p>Unlike the other groups, this one may be missing: blocks are then
 * written one at a time.
 */
public final class SectionHandles {
    private static final Logger LOG = Logger.getLogger(SectionHandles.class.getName());

    private static final Set<String> KNOWN = Set.of(
            "nonEmptyBlockCount", "fluidCount", "tickingBlockCount", "tickingFluidCount", "states", "biomes",
            "isClient", "specialCollidingBlocks", "tickingBlocks"
    );

    public static final boolean READY;

    public static final MethodHandle STATES;
    public static final MethodHandle DATA;
    public static final MethodHandle STORAGE;
    public static final MethodHandle PALETTE;
    public static final MethodHandle RAW;
    public static final MethodHandle BITS;
    public static final MethodHandle PALETTE_SIZE;
    public static final MethodHandle ID_FOR;
    public static final MethodHandle VALUE_FOR;
    public static final MethodHandle GET_COUNT;
    public static final MethodHandle SET_COUNT;
    public static final MethodHandle TICKS;
    public static final MethodHandle FLUID;
    public static final MethodHandle NO_FLUID;
    public static final MethodHandle SPECIAL;
    public static final MethodHandle COPY;
    public static final MethodHandle SET_DATA;

    static {
        MethodHandle[] found = new MethodHandle[17];
        boolean ready = false;
        try {
            find(found);
            ready = true;
        } catch (Throwable failure) {
            LOG.log(Level.INFO, "This server keeps its sections in another way; rollbacks will write one block at a time.", failure);
        }
        READY = ready;
        STATES = found[0];
        DATA = found[1];
        STORAGE = found[2];
        PALETTE = found[3];
        RAW = found[4];
        BITS = found[5];
        PALETTE_SIZE = found[6];
        ID_FOR = found[7];
        VALUE_FOR = found[8];
        GET_COUNT = found[9];
        SET_COUNT = found[10];
        TICKS = found[11];
        FLUID = found[12];
        NO_FLUID = found[13];
        SPECIAL = found[14];
        COPY = found[15];
        SET_DATA = found[16];
    }

    private static void find(MethodHandle[] found) throws ReflectiveOperationException {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        Class<?> section = ServerClass.SECTION.load();
        Class<?> container = ServerClass.CONTAINER.load();
        Class<?> data = ServerClass.CONTAINER_DATA.load();
        Class<?> storage = ServerClass.BIT_STORAGE.load();
        Class<?> palette = ServerClass.PALETTE.load();
        Class<?> resize = ServerClass.PALETTE_RESIZE.load();
        Class<?> stateBase = ServerClass.STATE_BASE.load();
        Class<?> fluid = ServerClass.FLUID_STATE.load();
        MethodType number = MethodType.methodType(int.class);
        MethodType question = MethodType.methodType(boolean.class);

        for (Field field : section.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && !KNOWN.contains(field.getName())) {
                throw new NoSuchFieldException("unknown section field " + field.getName());
            }
        }

        found[0] = Lookups.virtual(lookup, section, ServerMethod.GET_STATES.getId(), MethodType.methodType(container));
        found[1] = Lookups.getter(lookup, container, ServerField.CONTAINER_DATA.getId(), data);
        found[2] = Lookups.virtual(lookup, data, ServerMethod.STORAGE.getId(), MethodType.methodType(storage));
        found[3] = Lookups.virtual(lookup, data, ServerMethod.PALETTE.getId(), MethodType.methodType(palette));
        found[4] = Lookups.virtual(lookup, storage, ServerMethod.GET_RAW.getId(), MethodType.methodType(long[].class))
                .asType(MethodType.methodType(long[].class, Object.class));
        found[5] = Lookups.virtual(lookup, storage, ServerMethod.GET_BITS.getId(), number);
        found[6] = Lookups.virtual(lookup, palette, ServerMethod.GET_SIZE.getId(), number);
        found[7] = Lookups.virtual(
                lookup,
                palette,
                ServerMethod.ID_FOR.getId(),
                MethodType.methodType(int.class, Object.class, resize)
        );
        found[8] = Lookups.virtual(
                lookup,
                palette,
                ServerMethod.VALUE_FOR.getId(),
                MethodType.methodType(Object.class, int.class)
        );
        String count = ServerField.NON_EMPTY_BLOCK_COUNT.getId();
        found[9] = Lookups.getter(lookup, section, count, short.class);
        found[10] = Lookups.setter(lookup, section, count, short.class);
        found[11] = Lookups.virtual(lookup, stateBase, ServerMethod.IS_RANDOMLY_TICKING.getId(), question);
        found[12] = Lookups.virtual(
                lookup,
                stateBase,
                ServerMethod.GET_FLUID_STATE.getId(),
                MethodType.methodType(fluid)
        );
        found[13] = Lookups.virtual(lookup, fluid, ServerMethod.IS_EMPTY.getId(), question);
        found[14] = known(section)
                ? Lookups.statik(
                        lookup,
                        ServerClass.COLLISIONS.load(),
                        ServerMethod.IS_SPECIAL_COLLIDING_BLOCK.getId(),
                        MethodType.methodType(boolean.class, stateBase)
                )
                : null;
        found[15] = Lookups.virtual(lookup, container, ServerMethod.COPY.getId(), MethodType.methodType(container));
        found[16] = Lookups.setter(lookup, container, ServerField.CONTAINER_DATA.getId(), data);
    }

    private static boolean known(Class<?> section) {
        return Arrays.stream(section.getDeclaredFields()).anyMatch(it -> it.getName().equals("specialCollidingBlocks"));
    }

    private SectionHandles() { }
}
