package com.monstermilitia.compat.ntm;

import java.util.Random;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.SoundEvents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/**
 * Projectile helpers shared by the two NTM compat layers (Community Edition and Extended Edition).
 *
 * <p>Both editions throw their grenades through an entity constructor that places the projectile
 * relative to the look direction of the thrower, so a mob has to be turned towards its target first
 * and the flight has to be aimed above the target to make up for the gravity of the grenade.</p>
 */
public final class NtmProjectiles {

    /** Gravity a thrown grenade loses per tick, needed to aim above the target. */
    private static final double GRENADE_GRAVITY = 0.03D;
    /** Ticks a grenade is in the air per block of distance, used for the ballistic aim. */
    private static final double GRENADE_TICKS_PER_BLOCK = 1.0D;
    private static final double GRENADE_MIN_FLIGHT = 6.0D;
    private static final double GRENADE_MAX_FLIGHT = 60.0D;
    /**
     * Bounds of the sideways offset of a missed shot, in blocks. The offset is bigger than the
     * width of any vanilla mob, so a miss really passes next to the target instead of clipping it.
     */
    private static final double MISS_SIDE_MIN = 1.5D;
    private static final double MISS_SIDE_MAX = 3.0D;
    /** Vertical offset of a missed shot around the centre of the target, in blocks. */
    private static final double MISS_VERTICAL = 1.5D;

    private NtmProjectiles() {
    }

    /**
     * Turns the mob towards the target, so a projectile that leaves along the view axis of the
     * shooter hits what the mob is fighting instead of where its look helper happens to point.
     */
    public static void aim(EntityLiving mob, EntityLivingBase target) {
        aimAt(mob, target.posX, target.posY + (double) target.height * 0.5D, target.posZ);
    }

    /**
     * Turns the mob next to the target instead of at it ({@code ntm_gun_miss_chance}): the aim point
     * is shifted sideways past the target and above or below its centre, so the projectile leaves
     * along the same view axis but flies by. Bigger living targets are not compensated, a miss is a
     * miss.
     */
    public static void aimMiss(EntityLiving mob, EntityLivingBase target) {
        double dx = target.posX - mob.posX;
        double dz = target.posZ - mob.posZ;
        double horizontal = MathHelper.sqrt(dx * dx + dz * dz);
        if (horizontal < 1.0E-4D) {
            // No direction to shift sideways (the mob stands inside the target), plain aim.
            aim(mob, target);
            return;
        }
        Random rand = mob.getRNG();
        double side = MISS_SIDE_MIN + rand.nextDouble() * (MISS_SIDE_MAX - MISS_SIDE_MIN);
        if (rand.nextBoolean()) {
            side = -side;
        }
        // Perpendicular of the line of fire in the XZ plane.
        double x = target.posX - dz / horizontal * side;
        double z = target.posZ + dx / horizontal * side;
        double y = target.posY + (double) target.height * 0.5D
                + (rand.nextDouble() * 2.0D - 1.0D) * MISS_VERTICAL;
        aimAt(mob, x, y, z);
    }

    /** Points the whole body of the mob at the given point. */
    private static void aimAt(EntityLiving mob, double x, double y, double z) {
        double dx = x - mob.posX;
        double dz = z - mob.posZ;
        double dy = y - (mob.posY + (double) mob.getEyeHeight());
        double horizontal = MathHelper.sqrt(dx * dx + dz * dz);
        float yaw = (float) (MathHelper.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        float pitch = (float) (-(MathHelper.atan2(dy, horizontal) * (180.0D / Math.PI)));
        mob.rotationYaw = yaw;
        mob.rotationYawHead = yaw;
        mob.renderYawOffset = yaw;
        mob.rotationPitch = pitch;
    }

    /**
     * Aims the given projectile at the target, spawns it and plays the throw sound at the mob.
     *
     * @return whether the projectile was thrown, {@code false} when the target is closer than a
     *         tenth of a millimetre to the projectile (no direction to throw at)
     */
    public static boolean lob(EntityLiving mob, EntityLivingBase target, Entity projectile) {
        World world = mob.world;
        double dx = target.posX - projectile.posX;
        double dz = target.posZ - projectile.posZ;
        double dy = target.posY + (double) target.height * 0.5D - projectile.posY;
        double distance = MathHelper.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < 1.0E-4D) {
            return false;
        }
        double flight = MathHelper.clamp(distance * GRENADE_TICKS_PER_BLOCK,
                GRENADE_MIN_FLIGHT, GRENADE_MAX_FLIGHT);
        projectile.setVelocity(dx / flight, dy / flight + 0.5D * GRENADE_GRAVITY * flight,
                dz / flight);
        world.spawnEntity(projectile);
        world.playSound(null, mob.posX, mob.posY, mob.posZ, SoundEvents.ENTITY_ARROW_SHOOT,
                mob.getSoundCategory(), 0.5F, 0.4F / (mob.getRNG().nextFloat() * 0.4F + 0.8F));
        return true;
    }
}
