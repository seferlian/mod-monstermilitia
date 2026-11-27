package com.monstermilitia.events;

import java.util.ArrayList;
import java.util.List;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.combat.MilitiaCombatItems;
import com.monstermilitia.equipment.MilitiaEquipment;
import com.monstermilitia.world.MilitiaWorld;
import com.monstermilitia.world.MilitiaAttacker;

import com.monstermilitia.world.MilitiaRetaliation;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityCreature;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAINearestAttackableTarget;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.entity.monster.EntityIronGolem;
import net.minecraft.entity.monster.EntityMob;
import net.minecraft.entity.monster.EntitySnowman;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingSetAttackTargetEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.client.event.ConfigChangedEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * Forge-bus handlers of the mod: entity goal injection, friendly-fire prevention, config reload
 * and militia world lifecycle.
 *
 * <p>Entity registration itself lives in {@link MilitiaWorld},
 * which also calls {@link #addMilitiaGoals(EntityLiving)} for every attacker it tracks.</p>
 */
public class MilitiaEvents {

    /**
     * Adds the militia goals to a mob: the hold goal for engineers and, unless
     * {@code inject_vanilla_goals} is off, the extra target goals (animals, golems, snowmen).
     *
     * <p>The goals are recognised by their class instead of an NBT tag: AI tasks are not
     * persisted with the entity, so a tag would make the mob lose its goals after a chunk or
     * world reload while a fresh instance gets added on every registration. Goals are only added
     * while the militia is active, so mobs spawned during {@code passive_days} do not start
     * hunting before the grace period is over. Mobs that can see through blocks
     * ({@code enable_xray_for} with {@code xray_attacks} on) get goals that ignore the line of
     * sight check.</p>
     *
     * <p>The hold goal is synced on every call, so a config reload that drops the mob from
     * {@code included_builders} removes it again and stops a running bridge crossing or stair
     * climb.</p>
     */
    public static void addMilitiaGoals(EntityLiving mob) {
        if (!MonsterMilitiaConfig.isModEnabled() || !(mob instanceof EntityCreature)) {
            return;
        }
        World world = mob.world;
        if (world == null || world.isRemote || !MonsterMilitiaConfig.isActiveNow(world)) {
            return;
        }
        if (!MonsterMilitiaMod.isIncludedAttacker(mob)) {
            return;
        }

        EntityCreature creature = (EntityCreature) mob;
        syncHoldGoal(creature);
        if (!MonsterMilitiaConfig.injectVanillaGoals) {
            // A reload may have switched the extra target goals off; the mob keeps its own ones.
            removeTargetGoals(creature);
            return;
        }
        boolean checkSight = !MonsterMilitiaMod.isXrayEnabled(mob);
        if (MonsterMilitiaConfig.attackAnimals && !(mob instanceof EntityCreeper)
                && !hasMilitiaGoal(creature, EntityAnimal.class)) {
            creature.targetTasks.addTask(3,
                    new MilitiaTargetGoal<>(creature, EntityAnimal.class, checkSight));
        }
        if (!hasMilitiaGoal(creature, EntityIronGolem.class)) {
            creature.targetTasks.addTask(5,
                    new MilitiaTargetGoal<>(creature, EntityIronGolem.class, checkSight));
        }
        if (!hasMilitiaGoal(creature, EntitySnowman.class)) {
            creature.targetTasks.addTask(5,
                    new MilitiaTargetGoal<>(creature, EntitySnowman.class, checkSight));
        }

        if (MonsterMilitiaConfig.debug) {
            MonsterMilitiaMod.LOGGER.debug("Added militia target goals to {} (checkSight={})",
                    mob.getName(), checkSight);
        }
    }

    /** @return whether the militia goal for exactly this target type is already installed */
    private static boolean hasMilitiaGoal(EntityCreature creature, Class<?> targetClass) {
        for (EntityAITasks.EntityAITaskEntry entry : creature.targetTasks.taskEntries) {
            if (entry.action instanceof MilitiaTargetGoal
                    && ((MilitiaTargetGoal<?>) entry.action).militiaTargetClass == targetClass) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes every militia goal (hold and injected target goals) from the mob. Called when the
     * mob stops being an attacker or when the mod is switched off.
     *
     * @return the number of removed goals
     */
    public static int removeMilitiaGoals(EntityLiving mob) {
        if (!(mob instanceof EntityCreature)) {
            return 0;
        }
        EntityCreature creature = (EntityCreature) mob;
        int removed = removeTargetGoals(creature);
        if (removeHoldGoal(creature)) {
            removed++;
        }
        return removed;
    }

    /** Removes the injected target goals, returns how many were removed. */
    private static int removeTargetGoals(EntityCreature creature) {
        EntityAITasks targetTasks = creature.targetTasks;
        List<EntityAIBase> stale = new ArrayList<>(3);
        for (EntityAITasks.EntityAITaskEntry entry : targetTasks.taskEntries) {
            if (entry.action instanceof MilitiaTargetGoal) {
                stale.add(entry.action);
            }
        }
        for (int i = 0, size = stale.size(); i < size; i++) {
            targetTasks.removeTask(stale.get(i));
        }
        return stale.size();
    }

    /**
     * Installs or removes the hold goal of a mob, depending on its current role. Called on every
     * goal refresh, so the goal follows {@code included_builders} without a restart.
     *
     * <p>The same goal holds a mob on its bridge block and on its stair step, so it is installed for
     * every builder and only moves a mob while {@code state.bridging} or {@code state.climbing} is
     * set.</p>
     */
    private static void syncHoldGoal(EntityCreature creature) {
        MilitiaAttacker state = getState(creature);
        if (state != null && state.builder && state.mob == creature) {
            if (!hasHoldGoal(creature)) {
                // Priority 0 with the movement flag: the goal suspends the melee goal of the mob
                // while it waits for the next bridge block or stair step.
                creature.tasks.addTask(0, new MilitiaHoldGoal(creature, state));
            }
            return;
        }
        removeHoldGoal(creature);
        if (state != null) {
            state.resetBridge();
            state.resetClimb();
        }
    }

    /** @return the militia state of the mob, {@code null} when it is not tracked (yet) */
    private static MilitiaAttacker getState(EntityLiving mob) {
        MilitiaWorld militiaWorld = MonsterMilitiaMod.getExistingMilitiaWorld(mob.world);
        return (militiaWorld == null) ? null : militiaWorld.getAttackerState(mob);
    }

    /** @return whether the mob already has a hold goal */
    private static boolean hasHoldGoal(EntityCreature creature) {
        for (EntityAITasks.EntityAITaskEntry entry : creature.tasks.taskEntries) {
            if (entry.action instanceof MilitiaHoldGoal) {
                return true;
            }
        }
        return false;
    }

    /** Removes the hold goal of the mob, returns whether one was present. */
    private static boolean removeHoldGoal(EntityCreature creature) {
        List<EntityAIBase> stale = new ArrayList<>(1);
        for (EntityAITasks.EntityAITaskEntry entry : creature.tasks.taskEntries) {
            if (entry.action instanceof MilitiaHoldGoal) {
                stale.add(entry.action);
            }
        }
        for (int i = 0, size = stale.size(); i < size; i++) {
            creature.tasks.removeTask(stale.get(i));
        }
        return !stale.isEmpty();
    }

    /**
     * Target goal that remembers which class it hunts, so {@link #hasMilitiaGoal(EntityCreature,
     * Class)} can tell a goal of this mod from a vanilla one and duplicate injections are cheap.
     */
    private static final class MilitiaTargetGoal<T extends EntityLivingBase>
            extends EntityAINearestAttackableTarget<T> {

        private final Class<T> militiaTargetClass;

        private MilitiaTargetGoal(EntityCreature creature, Class<T> targetClass, boolean checkSight) {
            super(creature, targetClass, checkSight);
            this.militiaTargetClass = targetClass;
        }
    }

    /**
     * Movement goal of a builder that is crossing a bridge or climbing its staircase.
     *
     * <p>While the next block is not placed ({@code state.bridgePlaced == false}) the mob is held
     * on the center of the last solid block, so its melee goal cannot walk it off the edge during
     * {@code bridge_interval}. After a successful placement the goal walks the mob onto the new
     * block and waits there for the digger to advance the crossing.</p>
     *
     * <p>The same hold keeps an engineer on its stair step while the next step is prepared. The
     * goal zeroes the movement before {@code travel()} runs and snaps the mob back onto its step, so
     * the collisions of the other militia cannot push it off the staircase. As soon as the step is
     * placed ({@code state.climbStepReady}) the mob climbs it by itself and the goal only keeps the
     * other movement goals muted until the digger sees the mob on the step. It gives up after
     * {@code GIVE_UP_TICKS} without progress, but keeps the target.</p>
     *
     * <p>A single {@code clearPath()} in the digger would not be enough: the movement goals are
     * restarted on the setup pass of {@code EntityAITasks}, so the melee goal would re-issue a path
     * immediately. Priority {@code 0} plus the movement flag suspends every other movement goal of
     * the mob for as long as this goal runs.</p>
     */
    private static final class MilitiaHoldGoal extends EntityAIBase {

        /** Ticks a crossing or stair step may go without progress before the mob gives up on it. */
        private static final long GIVE_UP_TICKS = 200L;
        /** Distance from the center of the waiting block the mob is snapped back from. */
        private static final double SNAP_DISTANCE = 0.35D;
        /** Squared distance to the step block from which the mob counts as arrived. */
        private static final double STEP_REACH_SQ = 0.36D;

        private final EntityCreature mob;
        private final MilitiaAttacker state;

        private MilitiaHoldGoal(EntityCreature mob, MilitiaAttacker state) {
            this.mob = mob;
            this.state = state;
            // Movement only: the mob may still look at its target while it waits.
            this.setMutexBits(1);
        }

        @Override
        public boolean shouldExecute() {
            return this.state.mob == this.mob && this.mob.isEntityAlive()
                    && (this.state.bridging || this.state.climbing);
        }

        @Override
        public boolean shouldContinueExecuting() {
            return this.shouldExecute();
        }

        @Override
        public void startExecuting() {
            this.holdPosition();
        }

        @Override
        public void updateTask() {
            if (this.state.mob != this.mob) {
                return;
            }
            if (this.state.climbing) {
                if (this.mob.world.getTotalWorldTime() > this.state.climbTimeout) {
                    this.giveUpClimb();
                    return;
                }
                if (this.state.climbStepReady) {
                    // The step is placed: the mob climbs it by itself. Running on keeps the melee
                    // goal muted, so nothing walks the mob off the staircase in the meantime.
                    this.walkToClimbStep();
                    return;
                }
                this.holdPosition();
                return;
            }
            if (!this.state.bridging) {
                return;
            }
            if (this.mob.world.getTotalWorldTime() > this.state.bridgeTimeout) {
                this.giveUp();
                return;
            }
            if (this.state.bridgePlaced) {
                this.walkToStep();
            } else {
                this.holdPosition();
            }
        }

        @Override
        public void resetTask() {
            this.mob.getNavigator().clearPath();
            this.mob.moveForward = 0.0F;
            this.mob.moveStrafing = 0.0F;
        }

        /** Stops the mob on the center of the block it has to wait on. */
        private void holdPosition() {
            boolean climbing = this.state.climbing;
            this.mob.getNavigator().clearPath();
            // A move order onto the own position puts the move helper into its WAIT state, which is
            // what keeps the mob from stepping forward even if a goal re-pathed it this tick.
            this.mob.getMoveHelper().setMoveTo(this.mob.posX, this.mob.posY, this.mob.posZ, 0.0D);
            this.mob.moveForward = 0.0F;
            this.mob.moveStrafing = 0.0F;
            this.mob.motionX = 0.0D;
            this.mob.motionZ = 0.0D;
            double cx = (climbing ? this.state.climbStandX : this.state.bridgeStandX) + 0.5D;
            double cy = (climbing ? this.state.climbStandY : this.state.bridgeStandY) + 1.0D;
            double cz = (climbing ? this.state.climbStandZ : this.state.bridgeStandZ) + 0.5D;
            // The goal starts up to three ticks after the digger noticed the gap, so the mob may
            // have slipped towards the edge (or be pushed by the rest of the militia) in between.
            if (Math.abs(this.mob.posX - cx) > SNAP_DISTANCE
                    || Math.abs(this.mob.posZ - cz) > SNAP_DISTANCE
                    || this.mob.posY < cy - 0.2D) {
                this.mob.setPositionAndUpdate(cx, cy, cz);
                this.mob.motionX = 0.0D;
                this.mob.motionZ = 0.0D;
            }
        }

        /** Walks the mob onto the block that was just placed. */
        private void walkToStep() {
            double cx = this.state.bridgeX + 0.5D;
            double cy = this.state.bridgeY + 1.0D;
            double cz = this.state.bridgeZ + 0.5D;
            if (this.mob.getDistanceSq(cx, cy, cz) > STEP_REACH_SQ
                    && this.mob.getNavigator().noPath()) {
                this.mob.getNavigator().tryMoveToXYZ(cx, cy, cz, 1.0D);
            }
        }

        /** Walks the mob onto the stair step that was just placed. */
        private void walkToClimbStep() {
            double cx = this.state.climbStepX + 0.5D;
            double cy = this.state.climbStepY + 1.0D;
            double cz = this.state.climbStepZ + 0.5D;
            if (this.mob.getDistanceSq(cx, cy, cz) > STEP_REACH_SQ
                    && this.mob.getNavigator().noPath()) {
                this.mob.getNavigator().tryMoveToXYZ(cx, cy, cz, 1.0D);
            }
        }

        /** Drops the crossing when it cannot make progress (blocked block, unreachable step). */
        private void giveUp() {
            long now = this.mob.world.getTotalWorldTime();
            if (MonsterMilitiaConfig.debug) {
                MonsterMilitiaMod.LOGGER.debug("{} gave up on the bridge to x={} y={} z={}",
                        this.mob.getName(), this.state.bridgeX, this.state.bridgeY,
                        this.state.bridgeZ);
            }
            this.state.resetBridge();
            this.state.preferredTarget = null;
            // The remembered target has to go first: clearing the attack target would otherwise
            // restore it and walk the mob straight back into the same gap.
            this.state.seenTarget = null;
            // Do not let the next target search walk the mob straight back into the same gap.
            this.state.nextTargetSearch = now + GIVE_UP_TICKS;
            this.mob.setAttackTarget(null);
            this.mob.getNavigator().clearPath();
        }

        /** Drops the stair climb when the next step cannot be prepared (blocked column, ...). */
        private void giveUpClimb() {
            long now = this.mob.world.getTotalWorldTime();
            if (MonsterMilitiaConfig.debug) {
                MonsterMilitiaMod.LOGGER.debug("{} gave up on the stairs at x={} y={} z={}",
                        this.mob.getName(), this.state.climbStandX, this.state.climbStandY,
                        this.state.climbStandZ);
            }
            this.state.resetClimb();
            // Retry the ring the other way around: a protected block on one side of the target's
            // column then does not stall the same attempt forever.
            this.state.climbDirection = -this.state.climbDirection;
            // The target is kept: unlike a bridge the mob is not stuck on a single block, it can
            // fight, walk or try the stairs again after a short break.
            this.state.nextDig = now + GIVE_UP_TICKS;
            this.state.nextNav = 0L;
            this.mob.getNavigator().clearPath();
            this.mob.moveForward = 0.0F;
            this.mob.moveStrafing = 0.0F;
        }
    }

    /**
     * Shield block: an attacker that holds a shield in the off hand blocks a hit from the front.
     * The damage event is cancelled before the damage is applied, so the shield really keeps the mob
     * alive (a vanilla shield only reduces what comes through). The check runs before every other
     * damage handler, so a blocked hit does not even cause a flinch.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onLivingAttack(LivingAttackEvent event) {
        if (!MonsterMilitiaConfig.shieldBlock || !MonsterMilitiaConfig.isModEnabled()) {
            return;
        }
        EntityLivingBase victim = event.getEntityLiving();
        if (!(victim instanceof EntityLiving) || victim.world == null || victim.world.isRemote) {
            return;
        }
        // getExistingMilitiaWorld() instead of getMilitiaWorld(): registering a new listener while
        // the event bus is posting an event is not allowed.
        MilitiaWorld militiaWorld = MonsterMilitiaMod.getExistingMilitiaWorld(victim.world);
        EntityLiving mob = (EntityLiving) victim;
        if (militiaWorld == null || militiaWorld.getAttackerState(mob) == null) {
            return;
        }
        if (MilitiaCombatItems.blocksHit(mob, event.getSource())) {
            MilitiaCombatItems.blockHit(mob, event.getSource(), event.getAmount());
            event.setCanceled(true);
        }
    }

    /**
     * Passive retaliation: a mob from {@code retaliating_attackers} that is hit by a player
     * remembers the attacker. The AI itself is changed on the next world tick by
     * {@link MilitiaRetaliation}, because a hurt event can fire
     * while the AI task lists of the victim are being iterated.
     */
    @SubscribeEvent
    public void onLivingHurt(LivingHurtEvent event) {
        if (event.isCanceled() || !MonsterMilitiaConfig.isModEnabled()
                || !MonsterMilitiaConfig.enablePassiveRetaliation) {
            return;
        }
        EntityLivingBase victim = event.getEntityLiving();
        if (victim == null || victim.world == null || victim.world.isRemote) {
            return;
        }
        Entity source = event.getSource().getTrueSource();
        if (!(source instanceof EntityPlayer)) {
            return;
        }
        // getExistingMilitiaWorld() instead of getMilitiaWorld(): registering a new listener while
        // the event bus is posting an event is not allowed.
        MilitiaWorld militiaWorld = MonsterMilitiaMod.getExistingMilitiaWorld(victim.world);
        if (militiaWorld != null) {
            militiaWorld.getRetaliation().onHurt(victim, (EntityPlayer) source);
        }
    }

    /**
     * Keeps the militia mobs alive in daylight when {@code kill_mobs_daytime} is off, and keeps a
     * mob that wears a helmet alive even when it is on.
     *
     * <p>The mod only adds its own burn damage (see {@code MilitiaWorld}), but zombies and
     * skeletons also set themselves on fire in vanilla: the call happens in their
     * {@code onLivingUpdate()}, which runs after this event, while the fire tick (the damage and
     * the client side burning flag) runs in {@code Entity#onEntityUpdate()} at the start of the
     * next update, again after this event. Clearing the fire here therefore removes the vanilla
     * sun burn before it can hurt the mob or reach the client, and it stays removed because the
     * next success of the vanilla check is cleared by the next tick as well.</p>
     */
    @SubscribeEvent
    public void onLivingUpdate(LivingUpdateEvent event) {
        if (!MonsterMilitiaConfig.isModEnabled()) {
            return;
        }
        EntityLivingBase entity = event.getEntityLiving();
        World world = entity.world;
        if (world == null || world.isRemote || !entity.isBurning()
                || !MonsterMilitiaMod.isIncludedAttacker(entity)) {
            return;
        }
        // A helmet is the sun protection of the militia: it works with kill_mobs_daytime on as
        // well, so an equipped horde can hunt through the day without burning away.
        if (MonsterMilitiaConfig.killMobsDaytime && !MilitiaEquipment.hasHelmet(entity)) {
            return;
        }
        // Same test as the vanilla sun burn, so a mob in the shade or under a roof is left alone.
        if (!world.isDaytime() || entity.getBrightness() <= 0.5F
                || !world.canSeeSky(new BlockPos(entity.posX,
                        entity.posY + (double) entity.getEyeHeight(), entity.posZ))) {
            return;
        }
        // A mob standing in lava or in a fire block keeps burning: only the sun burn is removed, so
        // fire traps and lava still work during the day.
        if (entity.isInLava() || world.getBlockState(entity.getPosition()).getBlock() == Blocks.FIRE) {
            return;
        }
        entity.extinguish();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onAttackTarget(LivingSetAttackTargetEvent event) {
        if (!MonsterMilitiaConfig.isModEnabled()) {
            return;
        }
        EntityLivingBase entity = event.getEntityLiving();
        EntityLivingBase target = event.getTarget();
        // Monsters must not fight each other - the whole horde shares one target.
        if (!MonsterMilitiaConfig.attackOtherMobs && entity instanceof EntityMob
                && target instanceof EntityMob) {
            ((EntityMob) entity).setAttackTarget(null);
            return;
        }
        if (!(entity instanceof EntityLiving)) {
            return;
        }
        MilitiaWorld militiaWorld = MonsterMilitiaMod.getExistingMilitiaWorld(entity.world);
        if (militiaWorld == null) {
            return;
        }
        EntityLiving mob = (EntityLiving) entity;
        if (target != null) {
            militiaWorld.onTargetAssigned(mob, target);
            return;
        }
        // A vanilla target goal drops the attack target when it loses sight of it for 60 ticks or
        // when the target leaves its follow range (which is much smaller than aggro_range). A mob
        // of the militia that has seen a target once must not lose it that way, so the remembered
        // target is assigned again. A target that died, left the world or ran away is not restored
        // by the militia itself, that is decided by the world tick.
        militiaWorld.restoreSeenTarget(mob);
    }

    @SubscribeEvent
    public void onConfigChanged(ConfigChangedEvent.OnConfigChangedEvent event) {
        if (MonsterMilitiaMod.MODID.equals(event.getModID())) {
            MonsterMilitiaConfig.reload();
            MonsterMilitiaMod.LOGGER.info("Monster Militia config reloaded.");
        }
    }

    @SubscribeEvent
    public void onWorldLoad(WorldEvent.Load event) {
        World world = event.getWorld();
        if (world == null || world.isRemote || !(world instanceof WorldServer)) {
            return;
        }
        MonsterMilitiaMod.getMilitiaWorld(world);
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        World world = event.getWorld();
        if (world == null || world.isRemote) {
            return;
        }
        MonsterMilitiaMod.releaseMilitiaWorld(world);
    }
}

