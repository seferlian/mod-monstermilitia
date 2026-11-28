package com.monstermilitia.compat.ntmee;

import java.util.HashSet;
import java.util.Set;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.combat.MilitiaLineOfFire;
import com.monstermilitia.compat.ntm.NtmProjectiles;
import com.monstermilitia.world.MilitiaAttacker;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

/**
 * Fires the gun of the main hand and throws the grenade of the off hand of an attacker, Extended
 * Edition of HBM's Nuclear Tech.
 *
 * <p>The EE has no Sedna system, so there is no fire lambda and no state machine of the gun a mob
 * could use: a shot is the bullet entity of the configuration of the gun, spawned at the eye of the
 * shooter like the click handler of the item does it. What the click handler adds and a mob has to
 * provide itself is the aim, the number of projectiles of one shot (pellets per bullet times rounds
 * per cycle), the fire sound and the arm swing. Ammo is not consumed: a mob carries no ammo items
 * and never refills a magazine, the shot costs it nothing, exactly like the CE side.</p>
 *
 * <p>A gun whose projectiles cannot be spawned (an exotic gun that needs more of a player than a
 * rotation) is skipped for the rest of the session instead of disabling the compat through the kill
 * switch of {@link com.monstermilitia.compat.ntm.NtmCompat}.</p>
 *
 * <p>A mob holds its fire while another attacker of the militia stands on the line of fire to its
 * target ({@code avoid_friendly_fire}), see {@link MilitiaLineOfFire}. Guns and grenades share that
 * check, and a blocked attack is retried within a few ticks instead of skipping its whole interval.</p>
 */
public final class NtmEeCombat {

    /** Closest distance a grenade is thrown at, closer the mob simply hits with its weapon. */
    private static final double MIN_THROW_DISTANCE = 4.0D;
    /**
     * Highest number of projectiles of one shot: the pellet count of a shotgun (up to eight) times
     * the rounds of a cycle stays below it, an exotic gun cannot flood the world with entities.
     */
    private static final int MAX_BULLETS = 12;

    /** Guns whose projectiles threw an exception, skipped for the rest of the session. */
    private static final Set<String> FAILED_GUNS = new HashSet<>();
    /** Grenades whose entity threw an exception, skipped for the rest of the session. */
    private static final Set<String> FAILED_GRENADES = new HashSet<>();

    private NtmEeCombat() {
    }

    /** Forgets the guns and grenades that failed, a config reload may have removed them. */
    public static void reset() {
        FAILED_GUNS.clear();
        FAILED_GRENADES.clear();
    }

    /**
     * Runs the NTM attacks of one attacker. Called from the hot update of the world tick next to the
     * vanilla item attacks, so the mob only pays for the checks while it has a target.
     *
     * @param now current world tick
     */
    public static void update(EntityLiving mob, EntityLivingBase target, MilitiaAttacker state,
            long now) {
        World world = mob.world;
        if (world == null || world.isRemote || target == null || !target.isEntityAlive()) {
            return;
        }
        double distance = mob.getDistance(target);
        if (distance <= MonsterMilitiaConfig.ntmGunRange && now >= state.nextNtmGun) {
            // The point of this shot: the target, or a point next to it when the miss roll failed.
            Vec3d point = missRoll(mob) ? NtmProjectiles.missPoint(mob, target)
                    : MilitiaLineOfFire.targetPoint(target);
            if (MilitiaLineOfFire.friendOnLine(mob, target, point)) {
                // A friend stands in the line of fire: the shot is re-checked within a few ticks
                // instead of losing the whole interval, so the mob fires as soon as the way is free.
                state.nextNtmGun = MilitiaLineOfFire.blockedCooldown(now,
                        MonsterMilitiaConfig.ntmGunInterval);
            } else if (fireGun(mob, point)) {
                state.nextNtmGun = now + MonsterMilitiaConfig.ntmGunInterval;
            }
        }
        if (distance > MIN_THROW_DISTANCE && distance <= MonsterMilitiaConfig.ntmGrenadeRange
                && now >= state.nextNtmGrenade) {
            Vec3d point = MilitiaLineOfFire.targetPoint(target);
            if (MilitiaLineOfFire.friendOnLine(mob, target, point)) {
                state.nextNtmGrenade = MilitiaLineOfFire.blockedCooldown(now,
                        MonsterMilitiaConfig.ntmGrenadeInterval);
            } else if (throwGrenade(mob, target, point)) {
                state.nextNtmGrenade = now + MonsterMilitiaConfig.ntmGrenadeInterval;
            }
        }
    }

    /** @return whether the next shot is rolled as a miss ({@code ntm_gun_miss_chance}) */
    private static boolean missRoll(EntityLiving mob) {
        float chance = MonsterMilitiaConfig.ntmGunMissChance;
        return chance > 0.0F && mob.getRNG().nextDouble() < (double) chance;
    }

    /**
     * Fires the gun of the main hand once at the given point.
     *
     * @param point the point the shot is aimed at: the target, or a point next to it when the shot
     *        is rolled as a miss ({@code ntm_gun_miss_chance})
     * @return whether the gun fired
     */
    private static boolean fireGun(EntityLiving mob, Vec3d point) {
        ItemStack gun = mob.getItemStackFromSlot(EntityEquipmentSlot.MAINHAND);
        if (gun.isEmpty() || !NtmEeAccess.isGun(gun.getItem())) {
            return false;
        }
        NtmEeEquipment.Shot shot = NtmEeEquipment.findShot(gun);
        if (shot == null) {
            return false;
        }
        String id = String.valueOf(gun.getItem().getRegistryName());
        if (FAILED_GUNS.contains(id) || !NtmEeAccess.gunsEnabled()) {
            return false;
        }
        int key = shot.keyFor(NtmEeAccess.magType(gun));
        Object bullet = NtmEeAccess.bulletConfig(key);
        if (bullet == null) {
            FAILED_GUNS.add(id);
            return false;
        }
        // The projectile leaves along the view axis of the shooter, so the mob is turned first.
        NtmProjectiles.aimAt(mob, point);
        int count = bulletCount(shot, bullet, mob);
        try {
            for (int i = 0; i < count; i++) {
                NtmEeAccess.spawnBullet(mob.world, key, mob, EnumHand.MAIN_HAND);
            }
        } catch (RuntimeException e) {
            FAILED_GUNS.add(id);
            MonsterMilitiaMod.LOGGER.warn("Monster Militia: the NTM gun '{}' cannot be fired by "
                    + "a mob, it is skipped until the config is reloaded", id, e);
            return false;
        }
        playFireSound(mob, shot);
        if (!MonsterMilitiaConfig.ntmGunStillArms) {
            // Only the animation is skipped, the projectiles were spawned above already.
            mob.swingArm(EnumHand.MAIN_HAND);
        }
        return true;
    }

    /** @return the number of projectiles of one shot, pellets of the bullet times rounds a cycle */
    private static int bulletCount(NtmEeEquipment.Shot shot, Object bullet, EntityLiving mob) {
        // Same roll as ItemGunBase#getBullets: min plus a value below the difference to max.
        int min = Math.max(1, NtmEeAccess.bulletsMin(bullet));
        int max = Math.max(min, NtmEeAccess.bulletsMax(bullet));
        int pellets = min;
        if (max > min) {
            pellets += mob.getRNG().nextInt(max - min);
        }
        long count = (long) pellets * shot.roundsPerCycle();
        return (count > MAX_BULLETS) ? MAX_BULLETS : (int) count;
    }

    /**
     * Throws the grenade of the off hand once.
     *
     * @param point the point the throw is aimed at, the centre of the target
     * @return whether a grenade was thrown
     */
    private static boolean throwGrenade(EntityLiving mob, EntityLivingBase target, Vec3d point) {
        ItemStack offhand = mob.getItemStackFromSlot(EntityEquipmentSlot.OFFHAND);
        if (!NtmEeEquipment.isConfiguredGrenade(offhand)) {
            return false;
        }
        String id = NtmEeEquipment.idOf(offhand);
        if (FAILED_GRENADES.contains(id)) {
            return false;
        }
        // The thrower constructors of the NTM place the grenade relative to the look direction of
        // the mob, so it is turned towards the aim point like it is for a shot.
        NtmProjectiles.aimAt(mob, point);
        try {
            Entity grenade = NtmEeEquipment.newGrenade(mob.world, mob, offhand);
            if (grenade == null || !NtmProjectiles.lob(mob, target, grenade)) {
                return false;
            }
        } catch (RuntimeException e) {
            FAILED_GRENADES.add(id);
            MonsterMilitiaMod.LOGGER.warn("Monster Militia: the NTM grenade '{}' cannot be thrown "
                    + "by a mob, it is skipped until the config is reloaded", id, e);
            return false;
        }
        mob.swingArm(EnumHand.OFF_HAND);
        if (!MonsterMilitiaConfig.infiniteCombatItems) {
            offhand.shrink(1);
        }
        return true;
    }

    /**
     * Plays the fire sound of the gun at the mob: the EE plays it in the click handler of the gun
     * item, which only a player reaches.
     */
    private static void playFireSound(EntityLiving mob, NtmEeEquipment.Shot shot) {
        if (shot.sound() == null) {
            return;
        }
        mob.world.playSound(null, mob.posX, mob.posY, mob.posZ, shot.sound(),
                mob.getSoundCategory(), 1.0F, shot.pitch());
    }
}

