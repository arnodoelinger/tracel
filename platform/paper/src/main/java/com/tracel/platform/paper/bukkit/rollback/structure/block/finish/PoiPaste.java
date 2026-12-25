package com.tracel.platform.paper.bukkit.rollback.structure.block.finish;

import com.tracel.engine.model.rollback.PackedBlocks;
import com.tracel.platform.paper.bukkit.rollback.structure.block.StateTraits;
import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.LevelHandles;
import com.tracel.platform.paper.bukkit.rollback.structure.block.bridge.PoiHandles;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Tells the server which workstations, beds and nests a run brought and took away.
 *
 * <p>After every single one the server goes over all the others of the section to see whether it is still
 * a village. Here it does so once a run.
 */
public final class PoiPaste {
    private final Object level;
    private final StateTraits traits;

    public PoiPaste(Object level, StateTraits traits) {
        this.level = level;
        this.traits = traits;
    }

    /**
     * Blocks {@code from}..{@code to} of {@code tile}, all of one section and already written.
     */
    public void note(PackedBlocks tile, Object[] states, int from, int to) throws Throwable {
        Object section = null;
        for (int i = from; i < to; i++) {
            Object before = states[tile.expectedSlot(i)];
            Object next = states[tile.targetSlot(i)];
            if (((traits.of(before) | traits.of(next)) & StateTraits.POI) == 0) continue;
            Optional<?> was = (Optional<?>) PoiHandles.FOR_STATE.invokeExact(before);
            Optional<?> now = (Optional<?>) PoiHandles.FOR_STATE.invokeExact(next);
            if (was.equals(now)) continue;

            Object pos = LevelHandles.NEW_POS.invokeExact(tile.x(i), tile.y(i), tile.z(i));
            if (section == null) section = sectionAt(pos);
            if (section == null) {
                LevelHandles.UPDATE_POI.invokeExact(level, pos, before, next);
            } else {
                swap(section, pos, now.orElse(null));
            }
        }
        if (section != null) ((Runnable) PoiHandles.SET_DIRTY.invokeExact(section)).run();
    }

    private Object sectionAt(Object pos) throws Throwable {
        Object manager = PoiHandles.MANAGER.invokeExact(level);
        long key = (long) PoiHandles.SECTION_KEY.invokeExact(pos);
        return ((Optional<?>) PoiHandles.SECTION.invokeExact(manager, key)).orElse(null);
    }

    private static void swap(Object section, Object pos, Object type) throws Throwable {
        Map<?, ?> records = (Map<?, ?>) PoiHandles.RECORDS.invokeExact(section);
        Object gone = records.remove((short) PoiHandles.RELATIVE.invokeExact(pos));
        if (gone != null) {
            Map<?, ?> byType = (Map<?, ?>) PoiHandles.BY_TYPE.invokeExact(section);
            ((Set<?>) byType.get(PoiHandles.TYPE.invokeExact(gone))).remove(gone);
        }
        if (type == null) return;
        Runnable dirty = (Runnable) PoiHandles.SET_DIRTY.invokeExact(section);
        Object record = PoiHandles.NEW_RECORD.invokeExact(pos, type, (Object) dirty);
        boolean added = (boolean) PoiHandles.ADD.invokeExact(section, record);
    }
}
