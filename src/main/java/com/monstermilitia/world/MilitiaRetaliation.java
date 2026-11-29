package com.monstermilitia.world;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;

import net.minecraft.entity.EntityCreature;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.EntityAIAttackMelee;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAIAvoidEntity;
import net.minecraft.entity.ai.EntityAIFollowParent;
import net.minecraft.entity.ai.EntityAIMate;
import net.minecraft.entity.ai.EntityAIPanic;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.ai.EntityAITempt;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import net.minecraft.entity.passive.EntityTameable;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumHand;

/**
 * Passive retaliation of one dimension: mobs listed in {@code retaliating_attackers} never hunt
 * on their own, but they fight back after a player hits them.
 *
 * <p>Passive mobs have no attack goals at all and their {@link EntityAIPanic} /
 * {@link EntityAIAvoidEntity} goals keep them running away, so retaliation has to change the AI
 * of the mob for a short time: the fleeing goals (and the {@link EntityAITempt} /
 * {@link EntityAIMate} goals, which use the same movement control bits as a melee goal) are
 * suspended, an {@link EntityAIAttackMelee} goal is injected and the player is set as the attack
 * target. After {@code retaliation_timeout} ticks, when the player dies, flees or switches to
 * creative, everything is restored.</p>
 *
 * <p>A melee goal alone is not enough: vanilla only implements the damage of
 * {@code EntityLivingBase#attackEntityAsMob} in {@code EntityMob} and a few other mobs, every other
 * mob uses an empty stub, so a cow or pig "bites" without hurting anybody. Therefore the mob deals
 * {@code retaliation_damage} itself (see {@link #tryAttack(Retaliation, long)}) while it stands
 * next to its attacker.</p>
 *
 * <p>The AI is only modified in {@link #tick(long)}, which runs on the world tick event before
 * the entities are updated: a hurt event can fire while the victim's own AI task lists are being
 * iterated, and changing them at that moment would break the iteration.</p>
 *
 * <p>Retaliation is independent of the militia schedule: a bear that is punched at noon fights
 * back even when the militia is asleep.</p>
 *
 * <p>Hitting one mob alerts its herd: every mob of the same type within
 * {@code retaliation_group_radius} joins the fight, so a player who punches one cow of a meadow
 * gets the whole herd on their back instead of a single angry cow.</p>
 */
public class MilitiaRetaliation {

    /** A retaliating mob gives up when its attacker is farther away than this (in blocks). */
    private static final double MAX_DISTANCE_SQ = 32.0D * 32.0D;

    private final MilitiaWorld militiaWorld;
    private final Map<EntityLiving, Retaliation> states = new IdentityHashMap<>();

    MilitiaRetaliation(MilitiaWorld militiaWorld) {
        this.militiaWorld = militiaWorld;
    }

    /** @return the number of mobs that currently fight back in this world */
    public int size() {
        return this.states.size();
    }

    /** @return whether the mob is currently retaliating against a player */
    public boolean isRetaliating(EntityLiving mob) {
        return this.states.containsKey(mob);
    }

    /**
     * Called from the hurt event. Only records the intent and the attacker: the AI goals are
     * installed by the next {@link #tick(long)}, so the task lists are never modified while the
     * game iterates them.
     */
    public void onHurt(EntityLivingBase entity, EntityPlayer attacker) {
        if (!(entity instanceof EntityCreature) || entity.world == null || entity.world.isRemote) {
            return;
        }
        EntityCreature victim = (EntityCreature) entity;
        if (!MonsterMilitiaConfig.isModEnabled() || !MonsterMilitiaConfig.enablePassiveRetaliation) {
            return;
        }
        // {NoAI:1b}: the mob has no AI, so it must not hit back either - the melee hit of
        // tryAttack() is applied by the mod directly and needs no task at all.
        if (victim.isAIDisabled()) {
            return;
        }
        if (victim.world != this.militiaWorld.getWorld()
                || !MonsterMilitiaMod.isRetaliatingAttacker(victim)) {
            return;
        }
        if (attacker == null || !attacker.isEntityAlive() || attacker.world != this.militiaWorld.getWorld()
                || attacker.isCreative() || attacker.isSpectator()) {
            return;
        }
        // A pet must never attack its own owner.
        if (victim instanceof EntityTameable && ((EntityTameable) victim).isOwner(attacker)) {
            return;
        }
        long now = victim.world.getTotalWorldTime();
        startRetaliation(victim, attacker, now);
        alertNeighbours(victim, attacker, now);
    }

    /** Records the intent of one mob, stores its attacker and sets it as the attack target. */
    private void startRetaliation(EntityCreature mob, EntityPlayer attacker, long now) {
        Retaliation state = this.states.get(mob);
        if (state == null) {
            state = new Retaliation(mob);
            this.states.put(mob, state);
        }
        state.attacker = attacker;
        state.endTick = now + MonsterMilitiaConfig.retaliationTimeout;
        if (mob.getAttackTarget() != attacker) {
            mob.setAttackTarget(attacker);
        }
        if (MonsterMilitiaConfig.debug) {
            MonsterMilitiaMod.LOGGER.debug("{} will retaliate against {}",
                    mob.getName(), attacker.getName());
        }
    }

    /**
     * Lets the herd fight back: every mob of the same type around the victim joins the retaliation
     * within {@code retaliation_group_radius}. Only mobs the config actually allows to retaliate
     * are alerted, and a pet never turns against its own owner.
     */
    private void alertNeighbours(EntityCreature victim, EntityPlayer attacker, long now) {
        double radius = MonsterMilitiaConfig.retaliationGroupRadius;
        if (radius <= 0.0D) {
            return;
        }
        List<EntityLivingBase> neighbours = victim.world.getEntitiesWithinAABB(
                EntityLivingBase.class, victim.getEntityBoundingBox().grow(radius));
        int joined = 0;
        for (int i = 0, size = neighbours.size(); i < size; i++) {
            EntityLivingBase neighbour = neighbours.get(i);
            if (neighbour == victim || neighbour.getClass() != victim.getClass()
                    || !(neighbour instanceof EntityCreature)) {
                continue;
            }
            EntityCreature ally = (EntityCreature) neighbour;
            if (!ally.isEntityAlive() || ally.world != this.militiaWorld.getWorld()
                    || ally.isAIDisabled() || !MonsterMilitiaMod.isRetaliatingAttacker(ally)) {
                continue;
            }
            if (ally instanceof EntityTameable && ((EntityTameable) ally).isOwner(attacker)) {
                continue;
            }
            startRetaliation(ally, attacker, now);
            joined++;
        }
        if (joined > 0 && MonsterMilitiaConfig.debug) {
            MonsterMilitiaMod.LOGGER.debug("{} neighbour(s) of {} join the retaliation against {}",
                    joined, victim.getName(), attacker.getName());
        }
    }

    /** Called once per world tick, before the entities of the world are updated. */
    public void tick(long now) {
        if (this.states.isEmpty()) {
            return;
        }
        boolean enabled = MonsterMilitiaConfig.isModEnabled()
                && MonsterMilitiaConfig.enablePassiveRetaliation;
        Iterator<Map.Entry<EntityLiving, Retaliation>> iterator = this.states.entrySet().iterator();
        while (iterator.hasNext()) {
            Retaliation state = iterator.next().getValue();
            if (!enabled || !isValid(state, now)) {
                finish(state);
                iterator.remove();
                continue;
            }
            if (!state.injected) {
                inject(state);
            }
            // Nearest attackable target goals of a modded mob may pick something else, and the
            // vanilla revenge target would start the panic goal again, so both are re-asserted.
            if (state.mob.getAttackTarget() != state.attacker) {
                state.mob.setAttackTarget(state.attacker);
            }
            if (state.mob.getRevengeTarget() != null) {
                state.mob.setRevengeTarget(null);
            }
            tryAttack(state, now);
        }
    }

    /**
     * Deals the configured damage while the mob stands next to its attacker.
     *
     * <p>Vanilla only hurts through the {@code attackEntityAsMob} overrides of {@code EntityMob},
     * {@code EntityWolf} and a few others; every other mob (animals, MoC bears/boars, ...) inherits
     * the empty stub of {@code EntityLivingBase}, so its melee goal never damages the player. That is
     * why the damage is applied here. It is never lower than the mob's own {@code attackDamage}
     * attribute, and {@code EntityMob} like mobs keep hurting with their own attack goal as well;
     * the players invulnerability frames make sure both never stack.</p>
     */
    private void tryAttack(Retaliation state, long now) {
        EntityCreature mob = state.mob;
        if (MonsterMilitiaConfig.retaliationDamage <= 0.0D || now < state.nextAttackTick) {
            return;
        }
        EntityPlayer attacker = state.attacker;
        if (attacker.hurtResistantTime > 0) {
            // The player was hurt a moment ago (often by the mob itself): wait for the
            // invulnerability frames to end instead of stacking the hits.
            return;
        }
        double range = MonsterMilitiaConfig.retaliationAttackRange;
        if (mob.getDistanceSq(attacker) > range * range) {
            return;
        }
        float damage = (float) damageOf(mob);
        state.nextAttackTick = now + Math.max(1, MonsterMilitiaConfig.retaliationAttackInterval);
        mob.swingArm(EnumHand.MAIN_HAND);
        attacker.attackEntityFrom(DamageSource.causeMobDamage(mob), damage);
        if (MonsterMilitiaConfig.debug) {
            MonsterMilitiaMod.LOGGER.debug("{} hits {} for {} damage",
                    mob.getName(), attacker.getName(), damage);
        }
    }

    /**
     * @return the damage of one hit: {@code retaliation_damage}, raised to the mob's own
     *         {@code attackDamage} attribute when that is higher, so a reacting wolf or another mob
     *         with a working melee attack never hits weaker than before
     */
    private static double damageOf(EntityLiving mob) {
        double damage = MonsterMilitiaConfig.retaliationDamage;
        IAttributeInstance attribute = mob.getEntityAttribute(SharedMonsterAttributes.ATTACK_DAMAGE);
        if (attribute != null) {
            damage = Math.max(damage, attribute.getAttributeValue());
        }
        return damage;
    }

    /** Drops the retaliation of a single mob (death, chunk unload). */
    public void remove(EntityLiving mob) {
        Retaliation state = this.states.remove(mob);
        if (state != null) {
            finish(state);
        }
    }

    /** Restores the original AI of every tracked mob (mod disabled, world unloaded). */
    public void clear() {
        if (this.states.isEmpty()) {
            return;
        }
        for (Retaliation state : this.states.values()) {
            finish(state);
        }
        this.states.clear();
    }

    private boolean isValid(Retaliation state, long now) {
        EntityCreature mob = state.mob;
        EntityPlayer attacker = state.attacker;
        // A mob that was given {NoAI:1b} while it was retaliating is dropped here, so finish()
        // restores its goals and its attack target instead of leaving the mod driven melee behind.
        if (mob.world != this.militiaWorld.getWorld() || !mob.isEntityAlive() || mob.isAIDisabled()
                || now >= state.endTick) {
            return false;
        }
        if (attacker == null || !attacker.isEntityAlive() || attacker.world != mob.world
                || attacker.isCreative() || attacker.isSpectator()) {
            return false;
        }
        return mob.getDistanceSq(attacker) <= MAX_DISTANCE_SQ;
    }

    /**
     * Suspends the peaceful goals, adds a melee goal and remembers everything, so
     * {@link #finish(Retaliation)} can put the mob back exactly as it was.
     */
    private void inject(Retaliation state) {
        EntityCreature mob = state.mob;
        state.injected = true;
        // Copy first: removeTask() modifies the very set that would be iterated.
        for (EntityAITasks.EntityAITaskEntry entry : new ArrayList<>(mob.tasks.taskEntries)) {
            if (isPeacefulGoal(entry.action)) {
                state.suppressed.add(new SuppressedGoal(entry.action, entry.priority));
                mob.tasks.removeTask(entry.action);
            }
        }
        if (!hasMeleeGoal(mob)) {
            state.melee = new EntityAIAttackMelee(mob, 1.0D, false);
            mob.tasks.addTask(0, state.melee);
        }
        if (MonsterMilitiaConfig.debug) {
            MonsterMilitiaMod.LOGGER.debug("{} attacks {} ({} goal(s) suspended)",
                    mob.getName(), state.attacker.getName(), state.suppressed.size());
        }
    }

    /** Puts the vanilla goals of the mob back and stops it from hunting the player. */
    private void finish(Retaliation state) {
        EntityCreature mob = state.mob;
        mob.setAttackTarget(null);
        mob.setRevengeTarget(null);
        if (!state.injected) {
            return;
        }
        state.injected = false;
        mob.getNavigator().clearPath();
        if (state.melee != null) {
            mob.tasks.removeTask(state.melee);
            state.melee = null;
        }
        for (int i = 0, size = state.suppressed.size(); i < size; i++) {
            SuppressedGoal suppressed = state.suppressed.get(i);
            mob.tasks.addTask(suppressed.priority, suppressed.goal);
        }
        state.suppressed.clear();
    }

    /**
     * @return whether the goal makes the mob flee, follow its parent or ignore the player instead
     *         of fighting (the follow-parent goal would keep steering a baby away from the attacker)
     */
    private static boolean isPeacefulGoal(EntityAIBase goal) {
        return goal instanceof EntityAIPanic || goal instanceof EntityAIAvoidEntity
                || goal instanceof EntityAITempt || goal instanceof EntityAIMate
                || goal instanceof EntityAIFollowParent;
    }

    /** @return whether the mob already has a melee goal (wolves, bears of other mods, ...) */
    private static boolean hasMeleeGoal(EntityCreature mob) {
        for (EntityAITasks.EntityAITaskEntry entry : mob.tasks.taskEntries) {
            if (entry.action instanceof EntityAIAttackMelee) {
                return true;
            }
        }
        return false;
    }

    /** State of a single retaliating mob. */
    private static final class Retaliation {

        private final EntityCreature mob;
        private final List<SuppressedGoal> suppressed = new ArrayList<>(4);
        private EntityPlayer attacker;
        private EntityAIBase melee;
        private long endTick;
        private long nextAttackTick;
        private boolean injected;

        private Retaliation(EntityCreature mob) {
            this.mob = mob;
        }
    }

    /** A goal that was removed from the mob and has to be added back later. */
    private static final class SuppressedGoal {

        private final EntityAIBase goal;
        private final int priority;

        private SuppressedGoal(EntityAIBase goal, int priority) {
            this.goal = goal;
            this.priority = priority;
        }
    }
}
