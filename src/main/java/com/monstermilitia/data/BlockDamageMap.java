package com.monstermilitia.data;

/**
 * Block damage memory with a time to live, keyed by packed block positions
 * ({@link net.minecraft.util.math.BlockPos#toLong()}).
 *
 * <p>Every entry stores the damage a block has collected so far and the tick it was last hit on.
 * Entries that were not touched for {@code ttl} ticks are dropped again, so a wall the militia gave
 * up on regenerates instead of staying "half destroyed" for the rest of the server run.</p>
 *
 * <p>The backing map uses primitive {@code long} keys, so hitting the same block again neither
 * allocates a key object nor boxes a {@code Long}. The map is intentionally bounded by the caller
 * ({@code max_damaged_blocks}); it never grows beyond the number of distinct blocks currently being
 * damaged.</p>
 */
public final class BlockDamageMap {

    private static final class Value {
        int value;
        long lastHit;
    }

    private final LongObjectMap<Value> values;

    /**
     * @param capacity expected number of entries, only used to size the backing table
     */
    public BlockDamageMap(int capacity) {
        this.values = new LongObjectMap<>(Math.max(16, Math.min(capacity, 65536)));
    }

    /**
     * Adds damage to a block.
     *
     * @param key   packed block position ({@code BlockPos#toLong()})
     * @param delta damage of this hit
     * @param now   current world tick
     * @param ttl   age in ticks after which old damage is ignored
     * @return the damage the block had accumulated before this hit, {@code 0} for a fresh entry
     */
    public int increment(long key, int delta, long now, long ttl) {
        Value value = this.values.get(key);
        if (value == null) {
            value = new Value();
            this.values.put(key, value);
        } else if (now - value.lastHit > ttl) {
            value.value = 0;
        }
        value.lastHit = now;
        int previous = value.value;
        value.value = previous + delta;
        return previous;
    }

    public boolean contains(long key) {
        return this.values.contains(key);
    }

    public int size() {
        return this.values.size();
    }

    public int remove(long key, int def) {
        Value value = this.values.remove(key);
        return (value == null) ? def : value.value;
    }

    /** Forgets every entry that was not hit for {@code ttl} ticks. */
    public void purge(long now, long ttl) {
        this.values.retain((key, value) -> now - value.lastHit <= ttl);
    }

    public void clear() {
        this.values.clear();
    }
}
