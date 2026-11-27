package com.monstermilitia.world;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.monstermilitia.data.LongObjectMap;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.MathHelper;

/**
 * Spatial index of the non-player militia targets, bucketed by chunk.
 *
 * <p>Copying the whole {@code loadedEntityList} of the world for every attacker and every target
 * search is too expensive. Targets are registered once (join event, chunk load, reconcile pass) and
 * looked up by chunk, so a target search only touches the buckets around the attacker.</p>
 *
 * <p>Buckets are stored in a primitive {@code long} keyed map and every entity remembers its bucket
 * object, so neither the search path nor the registration boxes a {@code Long}.</p>
 */
public final class TargetIndex {

    /** One chunk bucket; it keeps its own key, so removing a bucket never recomputes it. */
    private static final class Bucket {
        private final long key;
        private final List<EntityLivingBase> entities = new ArrayList<>(4);

        Bucket(long key) {
            this.key = key;
        }
    }

    private final LongObjectMap<Bucket> buckets = new LongObjectMap<>(512);
    private final Map<EntityLivingBase, Bucket> bucketOf = new IdentityHashMap<>();

    public void add(EntityLivingBase entity) {
        remove(entity);
        long key = chunkKey(MathHelper.floor(entity.posX) >> 4, MathHelper.floor(entity.posZ) >> 4);
        Bucket bucket = this.buckets.get(key);
        if (bucket == null) {
            bucket = new Bucket(key);
            this.buckets.put(key, bucket);
        }
        bucket.entities.add(entity);
        this.bucketOf.put(entity, bucket);
    }

    public void remove(EntityLivingBase entity) {
        Bucket bucket = this.bucketOf.remove(entity);
        if (bucket == null) {
            return;
        }
        // Entity does not override equals, so this removes the exact instance.
        bucket.entities.remove(entity);
        if (bucket.entities.isEmpty()) {
            this.buckets.remove(bucket.key);
        }
    }

    public boolean contains(EntityLivingBase entity) {
        return this.bucketOf.containsKey(entity);
    }

    public boolean isEmpty() {
        return this.bucketOf.isEmpty();
    }

    public int size() {
        return this.bucketOf.size();
    }

    public void clear() {
        this.buckets.clear();
        this.bucketOf.clear();
    }

    /**
     * Adds every indexed target whose chunk is inside {@code radius} blocks of the given position.
     * The caller still has to filter by distance, the index only prunes whole chunks.
     */
    public void collectNear(double x, double z, int radius, List<EntityLivingBase> out) {
        int minX = (MathHelper.floor(x) - radius) >> 4;
        int maxX = (MathHelper.floor(x) + radius) >> 4;
        int minZ = (MathHelper.floor(z) - radius) >> 4;
        int maxZ = (MathHelper.floor(z) + radius) >> 4;
        for (int chunkX = minX; chunkX <= maxX; chunkX++) {
            for (int chunkZ = minZ; chunkZ <= maxZ; chunkZ++) {
                Bucket bucket = this.buckets.get(chunkKey(chunkX, chunkZ));
                if (bucket != null) {
                    out.addAll(bucket.entities);
                }
            }
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xFFFFFFFFL);
    }
}
