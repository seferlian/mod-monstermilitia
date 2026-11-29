package com.monstermilitia.equipment;

import java.util.ArrayList;
import java.util.List;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.world.World;

/**
 * Picks up dropped militia equipment for the attackers and engineers of one world.
 *
 * <p>Only items of the pool are watched: a stack the militia cannot use is never remembered, so the
 * scan stays cheap. An item is taken when a mob of the militia walks over it and the slot it
 * belongs into is empty, the rules are those of
 * {@link EquipmentLibrary#pickupSlot(boolean, net.minecraft.item.ItemStack)}. The whole stack is
 * taken at once, so a dropped gun keeps its magazine and a stack of pearls stays a stack.</p>
 *
 * <p>One instance belongs to one {@code MilitiaWorld} and is ticked from its world tick. Unlike the
 * equipment roll this mechanic has its own mode ({@code equipment_pickup}), which is why the tick
 * gets the current militia state instead of reading it: {@code ALWAYS} works while the militia
 * sleeps, {@code ACTIVE} only while it hunts and {@code NEVER} not at all.</p>
 */
public final class MilitiaPickup {

    /** Ticks between two scans, a drop does not have to be offered every tick. */
    private static final int INTERVAL = 2;
    /** Distance (in blocks) a mob reaches for a drop: it has to walk over the item. */
    private static final double RADIUS = 1.5D;

    private final World world;
    private final List<EntityItem> drops = new ArrayList<>();
    private int ticks;

    public MilitiaPickup(World world) {
        this.world = world;
    }

    /**
     * Remembers a dropped item that belongs to the militia equipment. Called for every entity of
     * the world, so the type and the item are checked first.
     */
    public void watch(Entity entity) {
        if (!(entity instanceof EntityItem)) {
            return;
        }
        EntityItem drop = (EntityItem) entity;
        if (drop.world != this.world || !EquipmentLibrary.isPoolItem(drop.getItem())) {
            return;
        }
        for (int i = 0, size = this.drops.size(); i < size; i++) {
            if (this.drops.get(i) == drop) {
                return;
            }
        }
        this.drops.add(drop);
    }

    /** Forgets a drop of an unloaded chunk, so the list never keeps dead references. */
    public void forget(Entity entity) {
        if (!(entity instanceof EntityItem)) {
            return;
        }
        for (int i = this.drops.size() - 1; i >= 0; i--) {
            if (this.drops.get(i) == entity) {
                this.drops.remove(i);
            }
        }
    }

    /**
     * Offers every known drop to the militia mobs around it. Called once per world tick.
     *
     * @param active whether the militia is active in this world right now
     */
    public void tick(boolean active) {
        if (this.drops.isEmpty() || !MonsterMilitiaConfig.isEquipmentPickupAllowed(active)) {
            return;
        }
        this.ticks++;
        if (this.ticks % INTERVAL != 0) {
            return;
        }
        for (int i = this.drops.size() - 1; i >= 0; i--) {
            EntityItem drop = this.drops.get(i);
            if (drop == null || drop.isDead || drop.getItem().isEmpty()
                    || drop.world != this.world) {
                this.drops.remove(i);
                continue;
            }
            if (pickUp(drop)) {
                this.drops.remove(i);
            }
        }
    }

    /**
     * @return whether the drop was taken by a mob
     */
    private boolean pickUp(EntityItem drop) {
        List<EntityLiving> mobs = this.world.getEntitiesWithinAABB(EntityLiving.class,
                drop.getEntityBoundingBox().grow(RADIUS),
                // A mob with {NoAI:1b} is not part of the militia, so it does not loot its gear.
                mob -> MonsterMilitiaMod.isIncludedAttacker(mob) && !mob.isAIDisabled());
        for (int i = 0, size = mobs.size(); i < size; i++) {
            if (MilitiaEquipment.pickUp(mobs.get(i), drop)) {
                return true;
            }
        }
        return false;
    }

    /** Drops the known items, the militia state is rebuilt from the loaded chunks. */
    public void clear() {
        this.drops.clear();
        this.ticks = 0;
    }
}
