package com.monstermilitia.data;

import java.util.Arrays;

/**
 * Primitive {@code long -> Object} hash map with open addressing (linear probing).
 *
 * <p>The chunk index and the block damage memory are keyed by packed positions, so a
 * {@code HashMap<Long, ...>} boxes a {@link Long} on every lookup and allocates at least one
 * {@code Long} per insertion. This map keeps the keys in a plain {@code long[]} and therefore does
 * not allocate at all while an existing entry is read or written.</p>
 *
 * <p>Not thread safe, {@code null} values are not supported.</p>
 */
public final class LongObjectMap<V> {

    /** Visitor used for time based eviction, entries that are not kept are removed. */
    public interface Visitor<V> {
        /** @return {@code true} to keep the entry, {@code false} to drop it */
        boolean visit(long key, V value);
    }

    private long[] keys;
    private Object[] values;
    private boolean[] used;
    private int size;
    private int capacity;
    private int threshold;

    private long[] scratchKeys;
    private Object[] scratchValues;

    /**
     * @param expected expected number of entries, the table is sized for at least twice as many
     */
    public LongObjectMap(int expected) {
        allocate(tableSize(expected));
    }

    private static int tableSize(int expected) {
        int entries = Math.max(1, Math.min(expected, 1 << 20));
        int cap = 16;
        long needed = (long) entries * 2L;
        while (cap < needed && cap < (1 << 22)) {
            cap <<= 1;
        }
        return cap;
    }

    private void allocate(int newCapacity) {
        this.capacity = newCapacity;
        this.keys = new long[newCapacity];
        this.values = new Object[newCapacity];
        this.used = new boolean[newCapacity];
        this.threshold = (int) (newCapacity * 0.7F);
        this.size = 0;
    }

    private int home(long key) {
        long hash = key * 0x9E3779B97F4A7C15L;
        return (int) (hash ^ (hash >>> 32)) & (this.capacity - 1);
    }

    private int find(long key) {
        int mask = this.capacity - 1;
        int index = home(key);
        while (this.used[index]) {
            if (this.keys[index] == key) {
                return index;
            }
            index = (index + 1) & mask;
        }
        return -1;
    }

    /** @return the value stored for the key, or {@code null} */
    @SuppressWarnings("unchecked")
    public V get(long key) {
        int index = find(key);
        return (index < 0) ? null : (V) this.values[index];
    }

    public boolean contains(long key) {
        return find(key) >= 0;
    }

    /**
     * Stores a value.
     *
     * @return the previous value, {@code null} when the key was not present yet
     */
    @SuppressWarnings("unchecked")
    public V put(long key, V value) {
        if (this.size >= this.threshold) {
            grow();
        }
        int mask = this.capacity - 1;
        int index = home(key);
        while (this.used[index]) {
            if (this.keys[index] == key) {
                V previous = (V) this.values[index];
                this.values[index] = value;
                return previous;
            }
            index = (index + 1) & mask;
        }
        this.used[index] = true;
        this.keys[index] = key;
        this.values[index] = value;
        this.size++;
        return null;
    }

    public V remove(long key) {
        int index = find(key);
        if (index < 0) {
            return null;
        }
        @SuppressWarnings("unchecked")
        V previous = (V) this.values[index];
        removeAt(index);
        return previous;
    }

    public int size() {
        return this.size;
    }

    public boolean isEmpty() {
        return this.size == 0;
    }

    public void clear() {
        Arrays.fill(this.used, false);
        Arrays.fill(this.values, null);
        this.size = 0;
    }

    /** Removes every entry the visitor rejects, survivors keep their key/value pair. */
    public void retain(Visitor<V> visitor) {
        if (this.size == 0) {
            return;
        }
        ensureScratch();
        int kept = 0;
        for (int i = 0; i < this.capacity; i++) {
            if (!this.used[i]) {
                continue;
            }
            @SuppressWarnings("unchecked")
            V value = (V) this.values[i];
            if (!visitor.visit(this.keys[i], value)) {
                continue;
            }
            this.scratchKeys[kept] = this.keys[i];
            this.scratchValues[kept] = value;
            kept++;
        }
        if (kept == this.size) {
            return;
        }
        Arrays.fill(this.used, false);
        Arrays.fill(this.values, null);
        this.size = 0;
        for (int i = 0; i < kept; i++) {
            insertRaw(this.scratchKeys[i], this.scratchValues[i]);
        }
    }

    private void insertRaw(long key, Object value) {
        int mask = this.capacity - 1;
        int index = home(key);
        while (this.used[index]) {
            if (this.keys[index] == key) {
                this.values[index] = value;
                return;
            }
            index = (index + 1) & mask;
        }
        this.used[index] = true;
        this.keys[index] = key;
        this.values[index] = value;
        this.size++;
    }

    /** Backward shift deletion keeps the probe chains of the remaining entries intact. */
    private void removeAt(int index) {
        int mask = this.capacity - 1;
        int hole = index;
        int next = (hole + 1) & mask;
        while (this.used[next]) {
            int home = home(this.keys[next]);
            boolean movable = (hole <= next)
                    ? (home <= hole || home > next)
                    : (home <= hole && home > next);
            if (movable) {
                this.keys[hole] = this.keys[next];
                this.values[hole] = this.values[next];
                this.used[hole] = true;
                hole = next;
            }
            next = (next + 1) & mask;
        }
        this.used[hole] = false;
        this.keys[hole] = 0L;
        this.values[hole] = null;
        this.size--;
    }

    private void grow() {
        int newCapacity = this.capacity << 1;
        if (newCapacity <= 0) {
            throw new IllegalStateException("LongObjectMap cannot grow beyond " + this.capacity);
        }
        long[] oldKeys = this.keys;
        Object[] oldValues = this.values;
        boolean[] oldUsed = this.used;
        int oldCapacity = this.capacity;
        allocate(newCapacity);
        for (int i = 0; i < oldCapacity; i++) {
            if (oldUsed[i]) {
                insertRaw(oldKeys[i], oldValues[i]);
            }
        }
    }

    private void ensureScratch() {
        if (this.scratchKeys == null || this.scratchKeys.length < this.threshold) {
            this.scratchKeys = new long[this.threshold];
            this.scratchValues = new Object[this.threshold];
        }
    }
}
