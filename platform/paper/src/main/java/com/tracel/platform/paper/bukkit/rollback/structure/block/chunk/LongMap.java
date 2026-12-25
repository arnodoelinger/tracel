package com.tracel.platform.paper.bukkit.rollback.structure.block.chunk;

import java.util.Arrays;
import java.util.Objects;

/**
 * Open-addressed map from a packed chunk key to a non-{@code null} value. A {@code null}
 * slot is empty.
 */
public final class LongMap<T> {
    private long[] keys = new long[16];
    private Object[] values = new Object[16];
    private int mask = 15;
    private int size;

    public static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    @SuppressWarnings("unchecked")
    public T get(long key) {
        int slot = mix(key) & mask;
        for (;;) {
            Object value = values[slot];
            if (value == null) return null;
            if (keys[slot] == key) return (T) value;
            slot = (slot + 1) & mask;
        }
    }

    public void put(long key, T value) {
        Objects.requireNonNull(value, "value");
        if (size * 2 >= keys.length && !containsKey(key)) rehash();
        insert(key, value);
    }

    public void clear() {
        if (size == 0) return;
        Arrays.fill(values, null);
        size = 0;
    }

    private static int mix(long key) {
        long hashed = key * 0x9E3779B97F4A7C15L;
        return (int) (hashed >>> 32);
    }

    private boolean containsKey(long key) {
        int slot = mix(key) & mask;
        for (;;) {
            Object value = values[slot];
            if (value == null) return false;
            if (keys[slot] == key) return true;
            slot = (slot + 1) & mask;
        }
    }

    private void insert(long key, T value) {
        int slot = mix(key) & mask;
        for (;;) {
            if (values[slot] == null) {
                keys[slot] = key;
                values[slot] = value;
                size++;
                return;
            }
            if (keys[slot] == key) {
                values[slot] = value;
                return;
            }
            slot = (slot + 1) & mask;
        }
    }

    @SuppressWarnings("unchecked")
    private void rehash() {
        long[] oldKeys = keys;
        Object[] oldValues = values;
        int next = keys.length << 1;
        keys = new long[next];
        values = new Object[next];
        mask = next - 1;
        size = 0;
        for (int i = 0; i < oldValues.length; i++) {
            if (oldValues[i] != null) insert(oldKeys[i], (T) oldValues[i]);
        }
    }
}
