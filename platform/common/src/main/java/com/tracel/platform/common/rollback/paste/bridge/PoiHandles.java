package com.tracel.platform.common.rollback.paste.bridge;

import com.tracel.platform.common.server.classes.ServerClass;
import com.tracel.platform.common.server.classes.ServerField;
import com.tracel.platform.common.server.classes.ServerMethod;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The list of workstations, beds and nests a section keeps for its villagers and bees.
 */
public final class PoiHandles {
    private static final Logger LOG = Logger.getLogger(PoiHandles.class.getName());

    public static final boolean READY;

    public static final MethodHandle FOR_STATE;
    public static final MethodHandle MANAGER;
    public static final MethodHandle SECTION_KEY;
    public static final MethodHandle SECTION;
    public static final MethodHandle RECORDS;
    public static final MethodHandle BY_TYPE;
    public static final MethodHandle SET_DIRTY;
    public static final MethodHandle RELATIVE;
    public static final MethodHandle NEW_RECORD;
    public static final MethodHandle TYPE;
    public static final MethodHandle ADD;

    static {
        MethodHandle[] found = new MethodHandle[11];
        boolean ready = false;
        try {
            find(found);
            ready = true;
        } catch (Throwable failure) {
            LOG.log(Level.INFO, "This server lists its workstations in another way; rollbacks will write them one at a time.", failure);
        }
        READY = ready;
        FOR_STATE = found[0];
        MANAGER = found[1];
        SECTION_KEY = found[2];
        SECTION = found[3];
        RECORDS = found[4];
        BY_TYPE = found[5];
        SET_DIRTY = found[6];
        RELATIVE = found[7];
        NEW_RECORD = found[8];
        TYPE = found[9];
        ADD = found[10];
    }

    private static void find(MethodHandle[] found) throws ReflectiveOperationException {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        Class<?> manager = ServerClass.POI_MANAGER.load();
        Class<?> section = ServerClass.POI_SECTION.load();
        Class<?> record = ServerClass.POI_RECORD.load();
        Class<?> holder = ServerClass.HOLDER.load();
        Class<?> blockPos = ServerClass.BLOCK_POS.load();
        Class<?> sectionPos = ServerClass.SECTION_POS.load();
        MethodHandles.Lookup inside = MethodHandles.privateLookupIn(section, lookup);

        found[0] = Lookups.statik(
                lookup,
                ServerClass.POI_TYPES.load(),
                ServerMethod.FOR_STATE.getId(),
                MethodType.methodType(Optional.class, ServerClass.BLOCK_STATE.load())
        ).asType(MethodType.methodType(Optional.class, Object.class));
        found[1] = Lookups.virtual(
                lookup,
                ServerClass.SERVER_LEVEL.load(),
                ServerMethod.GET_POI_MANAGER.getId(),
                MethodType.methodType(manager)
        );
        found[2] = Lookups.statik(
                lookup,
                sectionPos,
                ServerMethod.AS_LONG.getId(),
                MethodType.methodType(long.class, blockPos)
        );
        found[3] = Lookups.virtual(
                lookup,
                manager,
                ServerMethod.GET_OR_LOAD.getId(),
                MethodType.methodType(Optional.class, long.class)
        ).asType(MethodType.methodType(Optional.class, Object.class, long.class));
        found[4] = inside.unreflectGetter(section.getDeclaredField(ServerField.RECORDS.getId()))
                .asType(MethodType.methodType(Map.class, Object.class));
        found[5] = Lookups.getter(lookup, section, ServerField.BY_TYPE.getId(), Map.class)
                .asType(MethodType.methodType(Map.class, Object.class));
        found[6] = Lookups.getter(lookup, section, ServerField.SET_DIRTY.getId(), Runnable.class)
                .asType(MethodType.methodType(Runnable.class, Object.class));
        found[7] = Lookups.statik(
                lookup,
                sectionPos,
                ServerMethod.SECTION_RELATIVE_POS.getId(),
                MethodType.methodType(short.class, blockPos)
        );
        found[8] = Lookups.constructor(lookup, record, blockPos, holder, Runnable.class);
        found[9] = Lookups.virtual(
                lookup,
                record,
                ServerMethod.GET_POI_TYPE.getId(),
                MethodType.methodType(holder)
        );
        found[10] = Lookups.virtual(
                lookup,
                section,
                ServerMethod.ADD.getId(),
                MethodType.methodType(boolean.class, record)
        );
    }

    private PoiHandles() { }
}
