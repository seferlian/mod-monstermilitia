package com.monstermilitia.combat;

import java.util.List;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;

/**
 * Line of fire of the ranged attacks of the militia: a mob holds its fire while another attacker of
 * the militia stands between it and the point it aims at ({@code avoid_friendly_fire}).
 *
 * <p>The check follows the shot itself: the ray starts at the eyes of the shooter and ends at the
 * aim point of the projectile, which is the centre of the target or the point next to it when
 * {@code ntm_gun_miss_chance} rolled a miss. A block in between ends the ray early, so a mob behind
 * a wall never blocks an attack - the projectile would hit the wall first.</p>
 *
 * <p>Only entities the config lists as attackers count as friends ({@code included_attackers} and
 * {@code retaliating_attackers}, {@code excluded_attackers} wins over both). The target itself never
 * counts, so a mob that fights another attacker still fights it.</p>
 *
 * <p>The pre-fire check above covers the attacks the mod fires itself. Everything a militia mob
 * shoots through the ranged AI of its own class - the bow of a skeleton, the fireball of a blaze,
 * the potion of a witch, a spit, a bullet of an exotic gun the NTM compat does not own - never
 * passes through it, so the same rule is enforced on the projectile itself
 * ({@link #isFriendlyShot(EntityLiving, EntityLiving)}).</p>
 */
public final class MilitiaLineOfFire {

    /**
     * Half the width of the test, in blocks: a projectile is wider than a ray, so a shot grazing the
     * edge of the hitbox of a friend still counts as a hit on it.
     */
    private static final double RADIUS = 0.3D;
    /**
     * Ticks until a blocked attack is attempted again. The cooldown of an attack is not spent while
     * the line is blocked, but it is re-checked at this pace instead of every tick: a friend usually
     * steps out of the line within a moment, while a mob that stands behind its own front line would
     * otherwise raycast every single tick.
     */
    private static final long RECHECK_TICKS = 4L;

    private MilitiaLineOfFire() {
    }

    /** @return the centre of the target, which is the point a ranged attack is aimed at */
    public static Vec3d targetPoint(EntityLivingBase target) {
        return new Vec3d(target.posX, target.posY + (double) target.height * 0.5D, target.posZ);
    }

    /** @return whether a friend stands between the mob and the centre of its target */
    public static boolean friendOnLine(EntityLiving mob, EntityLivingBase target) {
        return friendOnLine(mob, target, targetPoint(target));
    }

    /**
     * @param point the point the projectile is aimed at, the miss point of a rolled miss included
     * @return whether another attacker of the militia stands on the way to that point
     */
    public static boolean friendOnLine(EntityLiving mob, EntityLivingBase target, Vec3d point) {
        if (!MonsterMilitiaConfig.avoidFriendlyFire || mob.world == null || mob.world.isRemote) {
            return false;
        }
        Vec3d start = mob.getPositionEyes(1.0F);
        Vec3d end = point;
        if (end.squareDistanceTo(start) < 1.0E-8D) {
            // The aim point sits in the eyes of the shooter, there is no line to check.
            return false;
        }
        // Same ray a thrown projectile travels: what stops the projectile first also ends the check,
        // a friend behind a wall never blocks the shot.
        RayTraceResult wall = mob.world.rayTraceBlocks(start, end, false, true, false);
        if (wall != null && wall.typeOfHit == RayTraceResult.Type.BLOCK && wall.hitVec != null) {
            end = wall.hitVec;
        }
        AxisAlignedBB beam = new AxisAlignedBB(
                Math.min(start.x, end.x), Math.min(start.y, end.y), Math.min(start.z, end.z),
                Math.max(start.x, end.x), Math.max(start.y, end.y), Math.max(start.z, end.z))
                .grow(RADIUS);
        List<Entity> entities = mob.world.getEntitiesWithinAABBExcludingEntity(mob, beam);
        for (int i = 0, size = entities.size(); i < size; i++) {
            Entity entity = entities.get(i);
            if (entity == target || !(entity instanceof EntityLivingBase) || !entity.isEntityAlive()) {
                continue;
            }
            if (entity.getEntityBoundingBox().grow(RADIUS).calculateIntercept(start, end) == null) {
                continue;
            }
            if (isMilitiaMob((EntityLivingBase) entity)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the tick a blocked attack is attempted again at, never later than the interval of the
     *         attack itself
     */
    public static long blockedCooldown(long now, int interval) {
        return now + Math.min((long) interval, RECHECK_TICKS);
    }

    /** @return whether the entity is one of the attackers the militia manages, so it is a friend */
    public static boolean isMilitiaMob(EntityLivingBase entity) {
        return MonsterMilitiaMod.isIncludedAttacker(entity)
                || MonsterMilitiaMod.isRetaliatingAttacker(entity);
    }

    /**
     * The same rule as {@link #friendOnLine(EntityLiving, EntityLivingBase)}, applied to a shot that
     * is already on its way: a friend that was hit by a projectile of another attacker of the
     * militia is not hurt by it ({@code avoid_friendly_fire}).
     *
     * <p>Needed for every attack the mod does not fire itself, because those are not checked before
     * the shot: the ranged AI of the mob (a skeleton keeps the vanilla bow, a blaze throws its own
     * fireballs) and guns of an edition the compat leaves alone both shoot straight at the target,
     * whatever stands in between.</p>
     *
     * @param shooter the mob the projectile belongs to, {@code null} when it has none
     * @param victim the entity the projectile would hit
     * @return whether the hit is friendly fire and has to be dropped
     */
    public static boolean isFriendlyShot(EntityLiving shooter, EntityLiving victim) {
        if (!MonsterMilitiaConfig.avoidFriendlyFire || shooter == null || victim == null
                || shooter == victim || shooter.world != victim.world) {
            return false;
        }
        if (!isMilitiaMob(shooter) || !isMilitiaMob(victim)) {
            return false;
        }
        // The target itself never counts, so a mob that was ordered to fight another attacker
        // (attack_other_mobs) still fights it - same exception as in friendOnLine().
        return shooter.getAttackTarget() != victim;
    }
}
