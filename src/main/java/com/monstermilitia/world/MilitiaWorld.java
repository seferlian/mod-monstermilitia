package com.monstermilitia.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;
import com.monstermilitia.combat.MilitiaCombatItems;
import com.monstermilitia.combat.MilitiaHazards;
import com.monstermilitia.compat.ntm.NtmCompat;
import com.monstermilitia.equipment.MilitiaEquipment;
import com.monstermilitia.equipment.MilitiaPickup;
import com.monstermilitia.events.MilitiaEvents;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.IRangedAttackMob;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.entity.monster.EntityMob;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathFinder;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.pathfinding.WalkNodeProcessor;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.util.DamageSource;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.DimensionType;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Server side militia state of one dimension: keeps track of attackers and targets, hands out
 * targets and drives the digger.
 *
 * <p>Entities are registered through {@link EntityJoinWorldEvent}, chunk load/unload and death
 * events instead of copying {@code loadedEntityList} on a timer. A full reconcile pass still runs
 * every 100 ticks as a safety net (entities that were already loaded when the world state was
 * created, or that missed their join event).</p>
 *
 * <p>Attackers close to a player (or to their current target) are "hot" and processed every tick,
 * all others are "cold" and only refreshed every {@code cold_interval} ticks. Digging, navigation
 * and target searches have their own throttles, which keeps the cost per tick independent of the
 * total militia size. Cold mobs still dig, they just do it once per {@code cold_interval}.</p>
 */
public class MilitiaWorld {

    private static final int RECONCILE_INTERVAL = 100;
    private static final int DIGGER_UPDATE_INTERVAL = 10;
    private static final int LINEAR_TARGET_LIMIT = 64;
    /** Ticks between two day time / full moon snapshots. */
    private static final int TIME_CHECK_INTERVAL = 5;
    /** Ticks between two hot/cold classifications of the same mob. */
    private static final int HOT_RECHECK_INTERVAL = 10;
    /** Number of closest non-player candidates that get a (expensive) line of sight check. */
    private static final int SIGHT_CHECKS = 3;
    /** Ticks between two reachability probes of the same mob (a probe runs the vanilla path finder). */
    private static final int PATH_CHECK_INTERVAL = 20;
    /** Ticks a follower may spend walking onto one stair step of an engineer before giving it up. */
    private static final long FOLLOW_TIMEOUT = 60L;
    /** Distance (in blocks) within which a truncated path probe proves that the mob is blocked. */
    private static final double BLOCKED_PROBE_DISTANCE = 3.0D;
    /**
     * Distance (in blocks) within which a creeper may trade itself for a hole in a wall. An
     * explosion farther away from the target opens nothing useful, so such a creeper keeps walking
     * instead of blowing itself up in front of an unrelated obstacle.
     */
    private static final double CREEPER_IGNITE_DISTANCE = 6.0D;
    /** Distance (in blocks) at which a ranged attacker counts as shooting from its current stand. */
    private static final double RANGED_STANDOFF = 15.0D;
    /**
     * Distance (in blocks) the mob walks towards its target in one navigation step. The mob does
     * not run to the target itself, the last part is covered by the digger and by the vanilla
     * attack goals, so a full path to the target would only be thrown away every few ticks.
     */
    private static final double NAVIGATION_DISTANCE = 15.0D;
    /** Ticks a mob may stand still although a walkable route to its target exists. */
    private static final long STALL_TIMEOUT = 60L;
    /** Movement (in blocks) that counts as progress of a mob, see {@link #isStalled}. */
    private static final double PROGRESS_EPSILON = 0.1D;

    private final World world;
    private final MilitiaDigger digger;
    private final MilitiaRetaliation retaliation;
    private final MilitiaHazards hazards;
    private final MilitiaPickup pickup;
    private final Map<EntityLiving, MilitiaAttacker> attackerStates = new IdentityHashMap<>();
    private final TargetIndex targetIndex = new TargetIndex();
    private final List<EntityLivingBase> searchScratch = new ArrayList<>();
    private final EntityLivingBase[] nearestTargets = new EntityLivingBase[SIGHT_CHECKS];
    private final double[] nearestDistances = new double[SIGHT_CHECKS];
    /**
     * Node processor of the fallback probe finder, used when a mob's navigator does not expose
     * its own processor. Configured like {@code PathNavigateGround} with the vanilla swimming
     * goal enabled, which is what nearly every attacker runs.
     */
    private final NodeProcessor probeProcessor = new WalkNodeProcessor();

    /** Registered attackers, the list is kept in sync with {@link #attackerStates}. */
    public final List<EntityLiving> attackers = new ArrayList<>();
    /** Online, non-spectator players of this world (refreshed every tick). */
    public final List<EntityPlayer> players = new ArrayList<>();
    /** Non-player targets (villagers, golems, ...), players are tracked by {@link #players}. */
    public final List<EntityLivingBase> targets = new ArrayList<>();

    public boolean isOverworld;
    public boolean isNether;
    public boolean isDay;

    private boolean active;
    private int ticks;
    private int worldTicks;
    private long worldDay;


    public MilitiaWorld(World world) {
        this.world = world;
        this.digger = new MilitiaDigger(this);
        this.retaliation = new MilitiaRetaliation(this);
        this.hazards = new MilitiaHazards(world);
        this.pickup = new MilitiaPickup(world);
        // The fallback probe finder has to walk and swim like the vanilla ground navigator that
        // nearly every attacker uses.
        this.probeProcessor.setCanEnterDoors(true);
        this.probeProcessor.setCanSwim(true);
        MonsterMilitiaMod.LOGGER.info("Registering world dimension {}", world.provider.getDimension());
        if (world.provider.getDimensionType() == DimensionType.OVERWORLD) {
            this.isOverworld = true;
        }
        if (world.provider.getDimensionType() == DimensionType.NETHER) {
            this.isNether = true;
        }
    }

    public World getWorld() {
        return this.world;
    }

    /** @return the passive retaliation state of this world, never {@code null} */
    public MilitiaRetaliation getRetaliation() {
        return this.retaliation;
    }

    /** @return whether the schedule and the {@code militia_*} dimension flags allow activity */
    public boolean isActive() {
        return this.active;
    }

    /** @return the age of the world in full days */
    public long getWorldDay() {
        return this.worldDay;
    }

    public boolean isSurface(Entity entity) {
        return entity != null && this.isOverworld && entity.posY > MonsterMilitiaConfig.surfaceLevel;
    }

    /** Called once per world tick. */
    public void run() {
        this.worldTicks++;
        long now = this.world.getTotalWorldTime();
        // Retaliation is independent of the day/night schedule, so it is ticked before the
        // active check. It also cleans itself up when the mod gets switched off.
        this.retaliation.tick(now);
        // Spilled fluids expire on their own tick as well: a bucket of lava must not outlive the
        // militia that placed it, even when the schedule switches the militia off right after.
        this.hazards.tick(now);
        if (!MonsterMilitiaConfig.isModEnabled()) {
            if (this.active || !this.attackers.isEmpty() || !this.targets.isEmpty()) {
                // enable_mod can also be changed by editing the file (and reloading the config),
                // not only by /militia off, so the cleanup is repeated until the state is empty.
                disableMilitia();
            }
            this.active = false;
            return;
        }
        refreshPlayers();
        // Day time changes slowly, so it is sampled instead of read every tick.
        if (this.worldTicks % TIME_CHECK_INTERVAL == 0 || this.worldTicks == 1) {
            this.worldDay = MonsterMilitiaConfig.getWorldDay(this.world);
            updateTime();
        }

        boolean wasActive = this.active;
        this.active = MonsterMilitiaConfig.isActiveNow(this.world);
        // Picking up gear has its own mode instead of following the schedule: ALWAYS has to work
        // while the militia sleeps, so the pickup is ticked before the inactive return below.
        this.pickup.tick(this.active);
        if (!this.active) {
            if (wasActive) {
                // The active time is over: drop the militia targets and goals first. The vanilla AI
                // takes over again; pickup and already-held NTM weapons are the documented
                // exceptions, so the dormant NTM pass below runs after the cleanup.
                goDormant();
            }
            updateDormantNtm(now);
            return;
        }

        this.ticks++;
        if (!wasActive) {
            // First active tick: pick up entities that joined while the militia was sleeping, give
            // every attacker its target goals exactly once and hand out the gear that was skipped
            // during the inactive time.
            reconcile();
            addGoals();
            equipWaiting();
        } else if (this.ticks % RECONCILE_INTERVAL == 0) {
            reconcile();
        }
        if (this.ticks % DIGGER_UPDATE_INTERVAL == 0) {
            this.digger.update(now);
        }

        for (int i = this.attackers.size() - 1; i >= 0; i--) {
            EntityLiving mob = this.attackers.get(i);
            MilitiaAttacker state = this.attackerStates.get(mob);
            if (state == null || !state.isValid() || mob.world != this.world) {
                removeAttackerAt(i);
                continue;
            }
            if (mob.isAIDisabled() || !MonsterMilitiaConfig.isMilitiaAllowed(mob)) {
                // The layer or dimension was disabled by a reload while the militia was active, or
                // the mob was given {NoAI:1b}: vanilla parks its AI completely
                // (EntityLiving#isServerWorld), so the militia has to let go of it as well -
                // otherwise the mod would keep walking, aiming and firing it without any goal.
                deactivate(mob, state);
                removeAttackerAt(i);
                continue;
            }
            refreshRoles(state);
            if (state.nextUpdate > now) {
                continue;
            }
            updateAttacker(state, now);
        }
    }

    private void addGoals() {
        for (int i = 0, size = this.attackers.size(); i < size; i++) {
            MilitiaEvents.addMilitiaGoals(this.attackers.get(i));
        }
    }

    /**
     * Hands out the gear that was skipped while the militia was sleeping: a mob that loads its chunk
     * in the inactive time is registered and tracked (and gets its goals back on activation), but
     * {@code registerAttacker} and {@code refreshRoles} skip the equipment roll while the militia is
     * inactive, so the roll happens here on the first active tick. Cheap for the mobs that already
     * rolled their gear, the NBT flag of {@link MilitiaEquipment#equipOnce} skips them.
     */
    private void equipWaiting() {
        for (int i = 0, size = this.attackers.size(); i < size; i++) {
            EntityLiving mob = this.attackers.get(i);
            MilitiaAttacker state = this.attackerStates.get(mob);
            if (state != null && MonsterMilitiaConfig.isMilitiaAllowed(mob)) {
                MilitiaEquipment.equipOnce(mob, state, this.world.rand);
            }
        }
    }

    /**
     * Lets a tracked mob use an already-held NTM gun or grenade while the militia sleeps. The mod
     * keeps the vanilla target of the mob; no militia goals, no remembered target and no new gear
     * are involved, so the only difference to vanilla AI is the weapon the mob already carries.
     * Passing a {@code null} target still strips the native NTM fire goal from the mob.
     */
    private void updateDormantNtm(long now) {
        if (!NtmCompat.isEnabled()) {
            return;
        }
        for (int i = 0, size = this.attackers.size(); i < size; i++) {
            EntityLiving mob = this.attackers.get(i);
            MilitiaAttacker state = this.attackerStates.get(mob);
            if (mob == null || state == null || !state.isValid() || mob.world != this.world
                    || mob.isAIDisabled() || !MonsterMilitiaConfig.isMilitiaAllowed(mob)) {
                continue;
            }
            EntityLivingBase target = mob.getAttackTarget();
            if (target != null && (target.world != this.world || !target.isEntityAlive()
                    || !mob.getEntitySenses().canSee(target))) {
                target = null;
            }
            NtmCompat.update(mob, target, state, now);
        }
    }

    /**
     * Hands the tracked mobs back to their vanilla AI when the active time is over: the injected
     * target goals and the hold goal are removed, a running crossing or stair climb is stopped and
     * the targets the militia picked are dropped. The gear a mob already received stays - the
     * militia sleeps, it does not disarm itself. Already-held NTM guns and grenades keep working
     * through {@link #updateDormantNtm(long)}. Everything is added again by {@link #addGoals()} on
     * the next activation.
     */
    private void goDormant() {
        for (int i = 0, size = this.attackers.size(); i < size; i++) {
            EntityLiving mob = this.attackers.get(i);
            deactivate(mob, this.attackerStates.get(mob));
        }
    }

    /** Drops every militia goal and target of one mob; the gear in its slots is left alone. */
    private void deactivate(EntityLiving mob, MilitiaAttacker state) {
        if (mob == null) {
            return;
        }
        // The seen target has to go first (same order as in disableMilitia): clearing the attack
        // target alone would restore the remembered one right away.
        if (state != null) {
            state.seenTarget = null;
            state.resetBridge();
            state.resetClimb();
            // A follower must not keep a stair step over the dormancy: the hold goal is removed
            // below, so nothing would walk it any more.
            state.resetFollow();
        }
        MilitiaEvents.removeMilitiaGoals(mob);
        mob.setAttackTarget(null);
        mob.setRevengeTarget(null);
        mob.getNavigator().clearPath();
    }

    /** Refreshes the cached config roles of the mob; a single comparison when nothing changed. */
    private void refreshRoles(MilitiaAttacker state) {
        long version = MonsterMilitiaConfig.getConfigVersion();
        if (state.rolesVersion == version) {
            return;
        }
        EntityLiving mob = state.mob;
        state.rolesVersion = version;
        // A listed mob only becomes an engineer with engineer_chance, so the militia keeps ordinary
        // attackers of the same kind next to the engineers.
        state.builder = MonsterMilitiaMod.isEngineer(mob);
        // One block per mob instead of one per world: different builders use different materials
        // from bridge_blocks, and a reload picks again with the new list.
        state.bridgeBlock = MonsterMilitiaMod.pickBridgeBlock(this.world.rand);
        state.xray = MonsterMilitiaMod.isXrayEnabled(mob);
        state.surfaceExcluded = MonsterMilitiaMod.isSurfaceExcluded(mob);
        // The builder block follows the role: it is given on registration and again whenever the
        // roles are refreshed, so an existing mob becomes a builder after a config reload too.
        // Outside the active time nothing new is handed out (equipWaiting() catches up on the next
        // activation), so a mob that loads its chunk in the daytime stays fully vanilla. The same
        // applies to a layer or dimension that is disabled by its militia_* flag.
        if (MonsterMilitiaConfig.isActiveNow(this.world)
                && MonsterMilitiaConfig.isMilitiaAllowed(mob)) {
            MilitiaEquipment.equipBuilderBlock(mob, state);
        }
        // A reload may have enabled or disabled inject_vanilla_goals or attack_animals. The hold
        // goal is synced by the same call, so a role change also stops a running crossing or climb.
        if (MonsterMilitiaConfig.isModEnabled()) {
            MilitiaEvents.addMilitiaGoals(mob);
        } else {
            MilitiaEvents.removeMilitiaGoals(mob);
        }
    }

    private void updateTime() {
        if (this.isOverworld) {
            long time = this.world.getWorldTime() % 24000L;
            if (time < 0L) {
                time += 24000L;
            }
            this.isDay = (time < 12200L || time > 23850L);
        } else {
            this.isDay = false;
        }
    }

    private void refreshPlayers() {
        this.players.clear();
        for (EntityPlayer player : this.world.playerEntities) {
            if (player != null && player.isEntityAlive() && !player.isCreative() && !player.isSpectator()) {
                this.players.add(player);
            }
        }
    }

    /**
     * @return whether the mob is close enough to a player (or its own target) for per tick work.
     *         The result is cached for {@link #HOT_RECHECK_INTERVAL} ticks instead of walking the
     *         player list on every single attacker tick.
     */
    private boolean isHot(MilitiaAttacker state, long now) {
        if (now < state.nextHotCheck) {
            return state.hot;
        }
        state.nextHotCheck = now + HOT_RECHECK_INTERVAL;
        EntityLiving mob = state.mob;
        double hotSq = (double) MonsterMilitiaConfig.hotRadius * MonsterMilitiaConfig.hotRadius;
        boolean hot = false;
        for (int i = 0, size = this.players.size(); i < size; i++) {
            if (mob.getDistanceSq(this.players.get(i)) <= hotSq) {
                hot = true;
                break;
            }
        }
        if (!hot) {
            EntityLivingBase current = mob.getAttackTarget();
            hot = current != null && current.isEntityAlive() && mob.getDistanceSq(current) <= hotSq;
        }
        state.hot = hot;
        return hot;
    }

    private EntityLivingBase validPreferredTarget(MilitiaAttacker state) {
        EntityLivingBase preferred = state.preferredTarget;
        if (preferred == null) {
            return null;
        }
        double range = MonsterMilitiaConfig.aggroRange;
        if (!preferred.isEntityAlive() || preferred.world != this.world
                || preferred.getDistanceSq(state.mob) > range * range) {
            state.preferredTarget = null;
            return null;
        }
        return preferred;
    }

    private void updateAttacker(MilitiaAttacker state, long now) {
        EntityLiving mob = state.mob;
        // The registry keeps its reference when the chunk of the mob is unloaded: such an entity is
        // not ticked (no AI, no navigation), so digging or repathing for it only edits the world
        // next to a frozen mob. The state is registered again from ChunkEvent.Load when the chunk
        // comes back, that is when the work is resumed.
        if (this.world.getChunkProvider().getLoadedChunk(MathHelper.floor(mob.posX) >> 4,
                MathHelper.floor(mob.posZ) >> 4) == null) {
            state.nextUpdate = now + MonsterMilitiaConfig.coldInterval;
            return;
        }
        boolean hot = isHot(state, now);

        // kill_mobs_daytime = false is handled by MilitiaEvents#onLivingUpdate, which also clears
        // the vanilla sun burn of zombies and skeletons. A helmet protects the mob either way.
        if (this.isDay && MonsterMilitiaConfig.killMobsDaytime && !mob.isNoDespawnRequired()
                && !MilitiaEquipment.hasHelmet(mob) && now >= state.nextBurn) {
            state.nextBurn = now + MonsterMilitiaConfig.burnInterval;
            // Vanilla conditions: only a mob in the sun burns, the shade of a tree or the space
            // under a roof protects it even when the sky light around the mob is high.
            if (MilitiaEvents.isInSunlight(mob)) {
                mob.setFire(8);
                mob.attackEntityFrom(DamageSource.ON_FIRE, 2.0F);
            }
        }

        // Preferred target first, then the target the mob already has (which keeps digging and
        // navigation running between two target searches), then a target the mob has seen once
        // (a line of sight check must not make it forget that target again), then a new search.
        EntityLivingBase target = validPreferredTarget(state);
        if (target == null) {
            EntityLivingBase current = mob.getAttackTarget();
            if (current != null) {
                target = validateExistingTarget(state, current);
            }
        }
        if (target == null) {
            target = validSeenTarget(state);
        }
        if (target == null && now >= state.nextTargetSearch) {
            state.nextTargetSearch = now + (hot
                    ? MonsterMilitiaConfig.targetSearchInterval
                    : MonsterMilitiaConfig.coldInterval);
            target = findTargetFor(mob, MonsterMilitiaConfig.aggroRange, state.xray, this.searchScratch);
        }

        if (target == null) {
            state.nextUpdate = now + (hot ? 1L : MonsterMilitiaConfig.coldInterval);
            return;
        }

        if (mob.getAttackTarget() != target) {
            rememberSeenTarget(state, target);
            mob.setAttackTarget(target);
            // The reachability cache belongs to the old target: probe the new one on the next dig.
            state.nextPathCheck = 0L;
            // A step of the old target's staircase is not needed any more either.
            state.resetFollow();
            state.nextFollow = 0L;
            if (MonsterMilitiaConfig.debug) {
                MonsterMilitiaMod.LOGGER.debug("Militia target of {} is now {} (xray={})",
                        mob.getName(), target.getName(), state.xray);
            }
        }

        long coldDelay = MonsterMilitiaConfig.coldInterval;
        boolean creeper = mob instanceof EntityCreeper;
        // Item attacks (pearl, bucket, charge) and the raised shield. Independent of the digging
        // below: a mob also uses them while it is nowhere near a wall.
        MilitiaCombatItems.update(mob, target, state, this.hazards, now);
        // Guns and grenades of the optional HBM's Nuclear Tech compat, a no-op without the mod.
        NtmCompat.update(mob, target, state, now);
        // Cold mobs keep digging/bridging, just at the cold refresh rate. Only mobs that can dig,
        // bridge or blow a wall up pay for the reachability probe.
        if ((state.builder || creeper) && now >= state.nextDig) {
            state.nextDig = now + (hot ? MonsterMilitiaConfig.digInterval : coldDelay);
            if (canDig(state) && needsToDig(state, target, now)) {
                if (state.builder) {
                    this.digger.process(mob, target, state);
                } else if (mob.getDistanceSq(target)
                        <= CREEPER_IGNITE_DISTANCE * CREEPER_IGNITE_DISTANCE) {
                    // A creeper never digs or builds: it ignites and lets its own vanilla fuse blow
                    // the obstacle up (see creepers_explode_walls). The explosion respects
                    // mobGriefing and kills the creeper, so the militia trades one mob for a hole.
                    // Only a target within CREEPER_IGNITE_DISTANCE makes that trade worthwhile: a
                    // creeper that is still far away keeps walking instead of wasting itself on a
                    // wall that does not lead to the target.
                    this.digger.igniteCreeper((EntityCreeper) mob);
                }
            } else if (state.climbing) {
                // A walkable route (or no digging permission) exists again: the engineer leaves the
                // staircase and the normal navigation takes it to the target.
                state.resetClimb();
                state.nextNav = 0L;
            }
        }

        // The step of the old target's staircase is not needed as soon as the target is not above
        // the mob any more (or the mob became an engineer itself).
        if (state.following && (state.builder || target.posY - mob.posY < 1.0D)) {
            state.resetFollow();
            state.nextNav = 0L;
            state.nextFollow = 0L;
        }

        if (!state.bridging && !state.climbing && !state.following && now >= state.nextNav) {
            state.nextNav = now + (hot ? MonsterMilitiaConfig.navInterval : coldDelay);
            double dx = target.posX - mob.posX;
            double dz = target.posZ - mob.posZ;
            // A mob standing still in front of a hole it just dug is following a path it computed
            // before the way was open: the vanilla navigator keeps a path until its last node is
            // reached, so the mob waits at the wall forever. A stalled mob gets its path (and the
            // cached line of sight that was taken through the wall) dropped and repaths.
            boolean stalled = isStalled(state, mob, now);
            // A mob that is not an engineer builds nothing, and the path finder never reports the
            // staircase of an engineer as a route: it ends in the cell below the target, so such a
            // mob just stands under a player on a platform. It walks the steps the engineer placed
            // instead, one step per navigation update. This has to run before the distance guard
            // below: the cell below a target is closer than three blocks, so a mob standing there
            // would never be given a step.
            boolean following = false;
            if (!state.builder && target.posY - mob.posY >= 1.0D && now >= state.nextFollow
                    && !hasWalkPath(state, target, now)) {
                BlockPos step = this.digger.findRouteStep(mob);
                if (step == null) {
                    // No engineer built a staircase nearby: retry at the cold rate instead of
                    // scanning the route memory on every navigation update.
                    state.nextFollow = now + coldDelay;
                } else {
                    state.following = true;
                    state.followX = step.getX();
                    state.followY = step.getY();
                    state.followZ = step.getZ();
                    state.followTimeout = now + FOLLOW_TIMEOUT;
                    following = true;
                    if (MonsterMilitiaConfig.debug) {
                        MonsterMilitiaMod.LOGGER.debug("{} follows a stair step at x={} y={} z={}",
                                mob.getName(), step.getX(), step.getY(), step.getZ());
                    }
                }
            }
            // Only (re)path when the navigator is idle: replacing a running path every few ticks
            // made mobs stutter or stop. The vertical part belongs to the digger, a navigation
            // point above/below the mob would put the path search into solid rock.
            if (!following && dx * dx + dz * dz > 9.0D && (mob.getNavigator().noPath() || stalled)) {
                if (stalled) {
                    mob.getNavigator().clearPath();
                    mob.getEntitySenses().clearSensingCache();
                    // Start a new stall window, otherwise a mob that cannot move even with a fresh
                    // path would run a path search on every navigation update.
                    state.progressKnown = false;
                }
                if (!navigateTowards(mob, target)) {
                    // Unreachable right now (wall, gap): retry at the cold rate instead of running
                    // a failed path search on every hot update.
                    state.nextNav = now + coldDelay;
                }
            }
        }
        state.nextUpdate = now + (hot ? 1L : coldDelay);
    }

    /**
     * Sends the mob {@code NAVIGATION_DISTANCE} blocks towards its target instead of onto the
     * target block, so it keeps walking in the right direction while the digger removes whatever
     * is in the way.
     *
     * <p>The navigation point keeps the Y level of the mob on purpose: the vertical part belongs to
     * the digger for an engineer, to the stair steps an engineer built for the rest of the militia
     * ({@link MilitiaDigger#findRouteStep}), and a point above or below the mob would make the
     * vanilla path finder search through solid rock.</p>
     *
     * @return whether the navigator accepted the path
     */
    private boolean navigateTowards(EntityLiving mob, EntityLivingBase target) {
        double dx = target.posX - mob.posX;
        double dz = target.posZ - mob.posZ;
        double distance = MathHelper.sqrt(dx * dx + dz * dz);
        double x = target.posX;
        double z = target.posZ;
        if (distance > NAVIGATION_DISTANCE) {
            x = mob.posX + dx / distance * NAVIGATION_DISTANCE;
            z = mob.posZ + dz / distance * NAVIGATION_DISTANCE;
        }
        return mob.getNavigator().tryMoveToXYZ(MathHelper.floor(x) + 0.5D,
                MathHelper.floor(mob.posY), MathHelper.floor(z) + 0.5D, 1.0D);
    }

    /**
     * Keeps an already assigned target while it is alive, in range and allowed.
     *
     * <p>Targets that fled beyond {@code aggro_range} are dropped, so a mob does not keep digging
     * towards a target that is no longer part of the militia's business.</p>
     */
    private EntityLivingBase validateExistingTarget(MilitiaAttacker state, EntityLivingBase current) {
        boolean invalid = !current.isEntityAlive() || current.world != this.world;
        if (!invalid && !MonsterMilitiaConfig.attackOtherMobs && current instanceof EntityMob) {
            invalid = true;
        }
        if (!invalid) {
            double range = MonsterMilitiaConfig.aggroRange;
            invalid = current.getDistanceSq(state.mob) > range * range;
        }
        if (invalid) {
            // Forget the remembered target before the attack target is cleared: clearing it fires
            // LivingSetAttackTargetEvent, and the handler would restore a target that is dropped
            // on purpose here.
            if (state.seenTarget == current) {
                state.seenTarget = null;
            }
            state.mob.setAttackTarget(null);
            return null;
        }
        return current;
    }

    /**
     * @return the target the mob has seen once, while it is still valid; {@code null} otherwise.
     *
     * <p>This is the reason an attacker does not lose a target to a line of sight check: the
     * vanilla target goals forget the attack target after 60 ticks without seeing it (and when it
     * leaves their follow range), which is exactly what a wall, a sealed base or a bridge in
     * between produces. The remembered target is validated like an assigned one, so a dead target,
     * a target of another world, a forbidden mob target or one that left
     * {@code aggro_range}/{@code aggro_vertical_range} still ends the hunt.</p>
     */
    private EntityLivingBase validSeenTarget(MilitiaAttacker state) {
        EntityLivingBase seen = state.seenTarget;
        if (seen == null) {
            return null;
        }
        boolean invalid;
        if (seen instanceof EntityPlayer) {
            EntityPlayer player = (EntityPlayer) seen;
            invalid = !MonsterMilitiaConfig.targetPlayers || player.isCreative() || player.isSpectator();
        } else {
            invalid = !MonsterMilitiaConfig.attackOtherMobs && seen instanceof EntityMob;
        }
        if (!invalid) {
            double range = MonsterMilitiaConfig.aggroRange;
            invalid = distanceSq(state.mob, seen, range * range,
                    MonsterMilitiaConfig.aggroVerticalRange) < 0.0D;
        }
        if (invalid) {
            state.seenTarget = null;
            return null;
        }
        return seen;
    }

    /**
     * Remembers a target as seen, so a later line of sight check cannot make the mob lose it.
     * Xray attackers keep every target they are given, they see through walls anyway.
     */
    private void rememberSeenTarget(MilitiaAttacker state, EntityLivingBase target) {
        if (state.seenTarget == target) {
            return;
        }
        if (state.xray || state.mob.getEntitySenses().canSee(target)) {
            state.seenTarget = target;
        }
    }

    /**
     * Called by {@link MilitiaEvents} whenever a mob gets an attack target: the militia remembers it
     * as seen when the mob can actually see it.
     */
    public void onTargetAssigned(EntityLiving mob, EntityLivingBase target) {
        MilitiaAttacker state = (mob == null) ? null : this.attackerStates.get(mob);
        if (state != null) {
            rememberSeenTarget(state, target);
        }
    }

    /**
     * Called by {@link MilitiaEvents} when the attack target of a mob is cleared. A target the mob
     * has seen once is not lost because of a line of sight check, so it is assigned again.
     *
     * <p>Only done while the militia is active: during {@code passive_days} or outside the night the
     * mod leaves the mobs to their own vanilla AI instead of keeping a target for them.</p>
     *
     * @return whether a target was restored
     */
    public boolean restoreSeenTarget(EntityLiving mob) {
        if (!this.active) {
            return false;
        }
        MilitiaAttacker state = (mob == null) ? null : this.attackerStates.get(mob);
        if (state == null) {
            return false;
        }
        EntityLivingBase seen = validSeenTarget(state);
        if (seen == null) {
            return false;
        }
        mob.setAttackTarget(seen);
        return true;
    }

    /** Finds the closest valid target around an attacker (players are prioritised). */
    public EntityLivingBase findTargetFor(EntityLiving attacker, int radius) {
        // Private buffer, so an API call from another mod cannot clobber a running search of the
        // tick loop (the shared buffer is not reentrant).
        return findTargetFor(attacker, radius, MonsterMilitiaMod.isXrayEnabled(attacker),
                new ArrayList<>(16));
    }

    /**
     * @param xray    whether the attacker sees through blocks, if {@code false} the vanilla entity
     *                senses are used
     * @param scratch caller supplied work list, must not be {@code null}
     */
    private EntityLivingBase findTargetFor(EntityLiving attacker, int radius, boolean xray,
            List<EntityLivingBase> scratch) {
        double radiusSq = (double) radius * radius;
        double vertical = MonsterMilitiaConfig.aggroVerticalRange;

        EntityLivingBase nearestPlayer = null;
        double nearestPlayerSq = Double.POSITIVE_INFINITY;
        if (MonsterMilitiaConfig.targetPlayers) {
            for (int i = 0, size = this.players.size(); i < size; i++) {
                EntityPlayer player = this.players.get(i);
                if (!isSameLayer(attacker, player)) {
                    continue;
                }
                double distanceSq = distanceSq(attacker, player, radiusSq, vertical);
                if (distanceSq < 0.0D || distanceSq >= nearestPlayerSq) {
                    continue;
                }
                if (!xray && !attacker.getEntitySenses().canSee(player)) {
                    continue;
                }
                nearestPlayer = player;
                nearestPlayerSq = distanceSq;
            }
        }

        scratch.clear();
        if (this.targets.size() <= LINEAR_TARGET_LIMIT) {
            scratch.addAll(this.targets);
        } else {
            this.targetIndex.collectNear(attacker.posX, attacker.posZ, radius, scratch);
        }

        EntityLivingBase[] best = this.nearestTargets;
        double[] bestSq = this.nearestDistances;
        int found = 0;
        for (int i = 0, size = scratch.size(); i < size; i++) {
            EntityLivingBase entity = scratch.get(i);
            if (!isSameLayer(attacker, entity)) {
                continue;
            }
            double distanceSq = distanceSq(attacker, entity, radiusSq, vertical);
            // Non-player targets are ranked lower, so players win ties. Candidates that cannot
            // beat the player are skipped before the expensive sight check.
            if (distanceSq < 0.0D || distanceSq * 2.0D >= nearestPlayerSq) {
                continue;
            }
            int slot = (found < SIGHT_CHECKS) ? found : SIGHT_CHECKS - 1;
            if (found == SIGHT_CHECKS && distanceSq >= bestSq[slot]) {
                continue;
            }
            while (slot > 0 && bestSq[slot - 1] > distanceSq) {
                bestSq[slot] = bestSq[slot - 1];
                best[slot] = best[slot - 1];
                slot--;
            }
            bestSq[slot] = distanceSq;
            best[slot] = entity;
            if (found < SIGHT_CHECKS) {
                found++;
            }
        }

        // Line of sight requires a raycast, so only the closest few candidates are checked.
        // xray attackers skip it entirely.
        for (int i = 0; i < found; i++) {
            EntityLivingBase entity = best[i];
            if (!xray && !attacker.getEntitySenses().canSee(entity)) {
                continue;
            }
            if (bestSq[i] * 2.0D < nearestPlayerSq) {
                return entity;
            }
            break;
        }
        return nearestPlayer;
    }

    /** @return squared distance, or {@code -1} when the entity is out of range or invalid */
    private double distanceSq(EntityLiving attacker, EntityLivingBase entity, double radiusSq, double vertical) {
        if (entity == null || entity == attacker || !entity.isEntityAlive() || entity.world != this.world) {
            return -1.0D;
        }
        double dx = attacker.posX - entity.posX;
        double dy = attacker.posY - entity.posY;
        double dz = attacker.posZ - entity.posZ;
        if (Math.abs(dy) > vertical) {
            return -1.0D;
        }
        if (dx * dx + dz * dz > radiusSq) {
            return -1.0D;
        }
        return dx * dx + dy * dy + dz * dz;
    }

    /** Surface mobs do not hunt underground and vice versa. */
    private boolean isSameLayer(EntityLiving attacker, EntityLivingBase entity) {
        if (!this.isOverworld || entity == null) {
            return true;
        }
        double surface = MonsterMilitiaConfig.surfaceLevel;
        return (attacker.posY > surface) == (entity.posY > surface);
    }

    /** @return whether the militia may dig in the dimension/height the mob currently stands in */
    private boolean canDig(MilitiaAttacker state) {
        EntityLiving mob = state.mob;
        if (state.surfaceExcluded && isSurface(mob)) {
            return false;
        }
        if (this.isOverworld) {
            if (mob.posY > MonsterMilitiaConfig.surfaceLevel) {
                return MonsterMilitiaConfig.isOverworldMilitia();
            }
            return MonsterMilitiaConfig.isUndergroundMilitia();
        }
        if (this.isNether) {
            return MonsterMilitiaConfig.militiaNether;
        }
        return MonsterMilitiaConfig.militiaDimensions;
    }

    /**
     * @return whether the mob still has to break or replace blocks to get to its target.
     *
     * <p>A walkable path means the militia leaves the world alone: mobs with a free route used to
     * dig through every hill and bridge every puddle on their way to the target. A ranged
     * attacker that can see the target from its current stand does not dig either - a skeleton
     * shooting over a fence must not tunnel through it. A crossing that was already started is
     * never interrupted here, the bridge state machine ends it at the next shore.</p>
     */
    private boolean needsToDig(MilitiaAttacker state, EntityLivingBase target, long now) {
        if (state.bridging) {
            return true;
        }
        if (isRangedAttackFromStand(state.mob, target)) {
            return false;
        }
        return !hasWalkPath(state, target, now);
    }

    /**
     * @return whether the vanilla path finder reaches the target, cached for
     *         {@link #PATH_CHECK_INTERVAL} ticks because every probe allocates a chunk cache and
     *         runs a full A* search
     */
    private boolean hasWalkPath(MilitiaAttacker state, EntityLivingBase target, long now) {
        if (now < state.nextPathCheck) {
            return state.pathFree;
        }
        state.nextPathCheck = now + PATH_CHECK_INTERVAL;
        state.pathFree = pathReaches(state.mob, target);
        if (MonsterMilitiaConfig.debug) {
            Path live = state.mob.getNavigator().getPath();
            String nav = "none";
            if (live != null) {
                int index = live.getCurrentPathIndex();
                String node = "end";
                if (index < live.getCurrentPathLength()) {
                    PathPoint p = live.getPathPointFromIndex(index);
                    node = p.x + "," + p.y + "," + p.z;
                }
                nav = "path " + index + "/" + live.getCurrentPathLength() + " node " + node;
            }
            // "age" is the mob's tick counter: a value that stops growing while the log keeps
            // printing means the mob is not ticked any more (chunk unloaded), which looks like a
            // mob that is stuck in front of the hole it dug.
            MonsterMilitiaMod.LOGGER.debug("{} walk path to {}: {} ({} blocks away) at [{},{},{}]"
                            + " age={} nav={} sight={}",
                    state.mob.getName(), target.getName(), state.pathFree ? "free" : "blocked",
                    (int) state.mob.getDistance(target), (float) state.mob.posX,
                    (float) state.mob.posY, (float) state.mob.posZ, state.mob.ticksExisted, nav,
                    state.mob.getEntitySenses().canSee(target));
        }
        return state.pathFree;
    }

    /**
     * @return whether a walkable path leads to the target.
     *
     * <p>The probe runs its own search instead of asking the mob's navigator: {@code
     * PathNavigate#getPathToEntityLiving} answers from the path the mob is currently following as
     * soon as that path points at the target's block, and a running path is a snapshot of an older
     * position. A digger working through a wall follows exactly such a path (the militia navigates
     * towards a point towards the target, which is the target's own block while it is closer than
     * 15 blocks), so the probe was answered with a partial path that ended far away, reported
     * "free" and the mob stopped digging in the middle of the wall.</p>
     *
     * <p>The vanilla finder also returns the best partial path when the target cannot be reached
     * (a mob at the edge of a ravine gets a path up to the edge), so a non-null result alone means
     * nothing. Two cases are told apart:</p>
     *
     * <ul>
     *     <li>The path reaches the target: it is a free route unless it crosses a column the
     *     builder would have to bridge (lava, water deeper than one block, a fatal drop). Mobs can
     *     swim, so water by itself does not make the route "blocked".</li>
     *     <li>The path ends somewhere else: {@code PathFinder} stops after 200 nodes and at
     *     {@code getPathSearchRange()}, so a partial path usually means "search truncated", not
     *     "blocked". Only a probe that ends within {@link #BLOCKED_PROBE_DISTANCE} blocks of the
     *     mob proves a real obstacle in front of it.</li>
     *     <li>The path never left the mob's own node: not even one neighbour is walkable, so the mob
     *     is sealed in. Standing on or right next to the target counts as reached (there is nothing
     *     to dig through), a diagonal neighbour does not - the corner between it and the target is a
     *     wall of its own and used to make the engineer stand still in front of a boxed in player.</li>
     * </ul>
     */
    private boolean pathReaches(EntityLiving mob, EntityLivingBase target) {
        Path path = findFreshPath(mob, target);
        PathPoint end = (path == null) ? null : path.getFinalPathPoint();
        if (end == null) {
            // The finder had no node at all that is closer to the target than the mob itself: the
            // target sits right behind a wall or the mob stands in a sealed pocket.
            if (MonsterMilitiaConfig.debug) {
                MonsterMilitiaMod.LOGGER.debug("{} probe found no path to {} at [{},{},{}]",
                        mob.getName(), target.getName(), MathHelper.floor(target.posX),
                        MathHelper.floor(target.posY), MathHelper.floor(target.posZ));
            }
            return false;
        }
        // A probe that never left the mob's own node proves that nothing around the mob is walkable:
        // the finder had no cell to move to at all, which is exactly what a player sealed in behind
        // a wall looks like when the mob stands diagonally in front of it. That only counts as
        // "already there" on the target's node or right next to it - a diagonal neighbour still has
        // the corner between the two and has to break the closest straight wall first.
        if (path.getCurrentPathLength() <= 1
                || (end.x == MathHelper.floor(mob.posX) && end.z == MathHelper.floor(mob.posZ)
                        && Math.abs(end.y - MathHelper.floor(mob.posY)) <= 1)) {
            return Math.abs(end.x - MathHelper.floor(target.posX))
                            + Math.abs(end.z - MathHelper.floor(target.posZ)) <= 1
                    && Math.abs(end.y - MathHelper.floor(target.getEntityBoundingBox().minY)) <= 1;
        }
        if (Math.abs(end.x - MathHelper.floor(target.posX)) > 1
                || Math.abs(end.z - MathHelper.floor(target.posZ)) > 1
                || Math.abs(end.y - MathHelper.floor(target.getEntityBoundingBox().minY)) > 1) {
            // The search was truncated instead of reaching the target: only a probe that did not
            // leave the mob means the mob is really walled in (a sealed base, a wall right in
            // front of it). Anything else is simply "the target is farther away than the search
            // radius", so the mob keeps walking and probes again in PATH_CHECK_INTERVAL ticks.
            double probe = Math.abs(end.x + 0.5D - mob.posX)
                    + Math.abs(end.y - mob.posY)
                    + Math.abs(end.z + 0.5D - mob.posZ);
            if (MonsterMilitiaConfig.debug) {
                MonsterMilitiaMod.LOGGER.debug("{} probe ends at [{},{},{}], {} blocks away from the mob",
                        mob.getName(), end.x, end.y, end.z, Math.round(probe));
            }
            return probe > BLOCKED_PROBE_DISTANCE;
        }
        // The vanilla finder wades through water and only penalises it with a higher node cost, so a
        // path across an ocean looks walkable and a builder would never start its bridge. A path
        // that crosses a column the builder would have to bridge is not a free route either. Index
        // 0 of a fresh path is the mob's own node, so the scan starts behind it.
        for (int i = 1, length = path.getCurrentPathLength(); i < length; i++) {
            PathPoint point = path.getPathPointFromIndex(i);
            if (this.digger.isBridgeGap(point.x, point.y, point.z)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Runs a fresh walk search from the current position of the mob to the target.
     *
     * <p>The search is not cached by the navigator, so a mob that is standing in a wall gets an
     * answer for the blocks around it and not for a path it computed before it started digging.
     * The node processor of the mob's own navigator is reused (and re-initialised by
     * {@link PathFinder} for this search) so doors, swimming and the mob size are treated exactly
     * like the mob's own AI paths. Both finders run on the server thread, one after the other.</p>
     *
     * @return the fresh path, {@code null} when the finder found no node closer to the target than
     *         the mob itself
     */
    private Path findFreshPath(EntityLiving mob, EntityLivingBase target) {
        PathNavigate navigator = mob.getNavigator();
        float range = navigator.getPathSearchRange();
        if (range < 1.0F) {
            range = 1.0F;
        }
        NodeProcessor processor = navigator.getNodeProcessor();
        if (processor == null) {
            // Custom navigators may not expose a processor, fall back to the vanilla walker.
            processor = this.probeProcessor;
        }
        // Same search box as PathNavigate#getPathToEntityLiving, so both searches see the same
        // blocks (the chunk cache is what makes a probe expensive, the finder itself is cheap).
        int extent = (int) (range + 16.0F);
        BlockPos center = new BlockPos(mob).up();
        ChunkCache cache = new ChunkCache(mob.world, center.add(-extent, -extent, -extent),
                center.add(extent, extent, extent), 0);
        return new PathFinder(processor).findPath(cache, mob, new BlockPos(target), range);
    }

    /**
     * @return whether the mob stood still for {@link #STALL_TIMEOUT} ticks although the last
     *         reachability probe found a walkable route to its target
     *
     * <p>Only mobs with a free route are checked: a mob that is digging or waiting for the next
     * bridge block is supposed to stand still, and one that is already in reach of its target has
     * no reason to move. The position is sampled on every call, so the check is "did the mob move
     * since the last navigation update" instead of a global timer.</p>
     */
    private boolean isStalled(MilitiaAttacker state, EntityLiving mob, long now) {
        if (!state.pathFree || state.bridging) {
            state.progressKnown = false;
            return false;
        }
        if (!state.progressKnown
                || Math.abs(mob.posX - state.progressX) > PROGRESS_EPSILON
                || Math.abs(mob.posY - state.progressY) > PROGRESS_EPSILON
                || Math.abs(mob.posZ - state.progressZ) > PROGRESS_EPSILON) {
            state.progressKnown = true;
            state.progressX = mob.posX;
            state.progressY = mob.posY;
            state.progressZ = mob.posZ;
            state.progressSince = now;
            return false;
        }
        return now - state.progressSince >= STALL_TIMEOUT;
    }

    /**
     * @return whether the mob is a ranged attacker that can see its target from where it stands.
     *
     * <p>Such a mob is already doing its job, digging towards the target would only make it leave
     * a good shooting position. The distance is a generic standoff instead of the private attack
     * range of the vanilla goals: it covers the bow ({@code 15} blocks) and most casters, while a
     * ranged mob that is out of its range and cannot walk closer still digs and bridges.</p>
     */
    private static boolean isRangedAttackFromStand(EntityLiving mob, EntityLivingBase target) {
        if (!(mob instanceof IRangedAttackMob) || !mob.getEntitySenses().canSee(target)) {
            return false;
        }
        return mob.getDistanceSq(target) <= RANGED_STANDOFF * RANGED_STANDOFF;
    }

    /** Registers an attacker, returns the existing state when the mob is already tracked. */
    public MilitiaAttacker registerAttacker(EntityLiving mob) {
        if (!MonsterMilitiaConfig.isModEnabled()) {
            return null;
        }
        // A mob with {NoAI:1b} is not managed at all: vanilla skips its whole AI task machinery
        // (EntityLiving#isServerWorld), while the mod drives a tracked mob directly - it would keep
        // aiming, firing and digging without a single task running.
        if (mob == null || mob.world != this.world || mob.isAIDisabled()
                || !MonsterMilitiaMod.isIncludedAttacker(mob)
                || !MonsterMilitiaConfig.isMilitiaAllowed(mob)) {
            return null;
        }
        MilitiaAttacker existing = this.attackerStates.get(mob);
        if (existing != null) {
            return existing;
        }
        MilitiaAttacker state = new MilitiaAttacker(mob, this.attackers.size());
        this.attackerStates.put(mob, state);
        this.attackers.add(mob);
        // Fills builder/bridgeBlock (the equipment roll needs the roles) and adds the goals.
        refreshRoles(state);
        // A mob that is registered outside the active time stays vanilla: no gear is rolled here,
        // equipWaiting() does it on the first active tick. The gate is inside registerAttacker
        // because this is the only equip site that is reached while the militia sleeps.
        if (MonsterMilitiaConfig.isActiveNow(this.world)
                && MonsterMilitiaConfig.isMilitiaAllowed(mob)) {
            MilitiaEquipment.equipOnce(mob, state, this.world.rand);
        }
        return state;
    }

    /**
     * @return the militia state of a tracked mob, {@code null} when the mob is not an attacker of
     *         this world (yet)
     */
    public MilitiaAttacker getAttackerState(EntityLiving mob) {
        return (mob == null) ? null : this.attackerStates.get(mob);
    }

    /** Registers a non-player target. */
    public void registerTarget(EntityLivingBase target) {
        if (target == null || target instanceof EntityPlayer || target.world != this.world
                || !MonsterMilitiaMod.isIncludedTarget(target) || this.targetIndex.contains(target)) {
            return;
        }
        this.targets.add(target);
        this.targetIndex.add(target);
    }

    public void unregisterTarget(EntityLivingBase target) {
        if (target == null) {
            return;
        }
        this.targetIndex.remove(target);
        this.targets.remove(target);
    }

    /**
     * Registers a mob and gives it a preferred target (used by the API and the digger's
     * compatibility method).
     */
    public void addMilitiaMob(EntityLiving mob, EntityLivingBase target) {
        MilitiaAttacker state = registerAttacker(mob);
        if (state == null) {
            return;
        }
        if (target != null && target.isEntityAlive() && target.world == this.world) {
            state.preferredTarget = target;
            state.nextTargetSearch = 0L;
            registerTarget(target);
        }
    }

    /** Drops cached block data after a config reload. */
    public void invalidateCaches() {
        this.digger.invalidateCaches();
    }

    private void removeAttackerAt(int index) {
        if (index < 0 || index >= this.attackers.size()) {
            return;
        }
        EntityLiving mob = this.attackers.get(index);
        // The mob is no longer part of the militia, so it must not keep hunting animals/golems.
        MilitiaEvents.removeMilitiaGoals(mob);
        this.attackerStates.remove(mob);
        int last = this.attackers.size() - 1;
        if (index != last) {
            EntityLiving moved = this.attackers.get(last);
            this.attackers.set(index, moved);
            MilitiaAttacker movedState = this.attackerStates.get(moved);
            if (movedState != null) {
                movedState.index = index;
            }
        }
        this.attackers.remove(last);
    }

    private void removeAttacker(EntityLiving mob) {
        MilitiaAttacker state = this.attackerStates.get(mob);
        int index = (state == null) ? -1 : state.index;
        if (index < 0 || index >= this.attackers.size() || this.attackers.get(index) != mob) {
            // The cached index is stale, fall back to a linear search (Entity has no equals()).
            index = this.attackers.indexOf(mob);
        }
        if (index >= 0) {
            removeAttackerAt(index);
        } else {
            this.attackerStates.remove(mob);
        }
    }

    /** Safety net: re-registers missed entities and drops entities that no longer qualify. */
    private void reconcile() {
        for (int i = this.attackers.size() - 1; i >= 0; i--) {
            EntityLiving mob = this.attackers.get(i);
            if (mob == null || !mob.isEntityAlive() || mob.world != this.world
                    || !MonsterMilitiaMod.isIncludedAttacker(mob)) {
                removeAttackerAt(i);
            }
            // Goals are installed once on registration/activation, not on every pass: adding them
            // repeatedly made Forge log "Goal selector failed to add ..." during big militia.
        }
        for (int i = this.targets.size() - 1; i >= 0; i--) {
            EntityLivingBase target = this.targets.get(i);
            if (target == null || !target.isEntityAlive() || target.world != this.world
                    || !MonsterMilitiaMod.isIncludedTarget(target)) {
                unregisterTarget(target);
                continue;
            }
            // Entities may have moved to another chunk since the last pass.
            this.targetIndex.add(target);
        }
        List<Entity> loaded = this.world.loadedEntityList;
        for (int i = 0, size = loaded.size(); i < size; i++) {
            handleEntity(loaded.get(i));
        }
    }

    private void handleEntity(Entity entity) {
        if (entity == null || entity.world != this.world || entity instanceof EntityPlayer) {
            return;
        }
        // A dropped item is remembered independently of enable_mod: a stack that fell on the ground
        // while the mod was off is already known after /militia on, without a new join event.
        if (entity instanceof EntityItem) {
            this.pickup.watch(entity);
            return;
        }
        if (!MonsterMilitiaConfig.isModEnabled()) {
            return;
        }
        if (entity instanceof EntityLiving && MonsterMilitiaMod.isIncludedAttacker(entity)) {
            registerAttacker((EntityLiving) entity);
            return;
        }
        if (entity instanceof EntityLivingBase && MonsterMilitiaMod.isIncludedTarget(entity)) {
            registerTarget((EntityLivingBase) entity);
        }
    }

    private void dropEntity(Entity entity) {
        this.pickup.forget(entity);
        if (entity instanceof EntityLiving) {
            this.retaliation.remove((EntityLiving) entity);
        }
        if (entity instanceof EntityLivingBase) {
            unregisterTarget((EntityLivingBase) entity);
        }
        if (entity instanceof EntityLiving) {
            MilitiaAttacker state = this.attackerStates.get(entity);
            if (state != null) {
                removeAttacker((EntityLiving) entity);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onEntityJoin(EntityJoinWorldEvent event) {
        if (event.getWorld() == this.world) {
            handleEntity(event.getEntity());
        }
    }

    /**
     * Second join handler, run after every other mod handled the event: the NTM adds its own fire
     * goal to a mob that holds one of its guns, and this handler takes that goal off a militia mob
     * again (see {@link NtmCompat#suppressNativeFireTask}). The equipment roll happens on the same
     * event at {@link EventPriority#HIGHEST}, so the gun is already in the main hand when the NTM
     * checks for it.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onEntityJoinLate(EntityJoinWorldEvent event) {
        if (event.getWorld() != this.world || !(event.getEntity() instanceof EntityLiving)) {
            return;
        }
        EntityLiving mob = (EntityLiving) event.getEntity();
        NtmCompat.suppressNativeFireTask(mob, getAttackerState(mob));
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() != null && event.getEntity().world == this.world) {
            dropEntity(event.getEntity());
        }
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (event.getWorld() != this.world) {
            return;
        }
        Chunk chunk = event.getChunk();
        for (ClassInheritanceMultiMap<Entity> map : chunk.getEntityLists()) {
            if (map.isEmpty()) {
                continue;
            }
            for (Entity entity : map) {
                handleEntity(entity);
            }
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getWorld() != this.world) {
            return;
        }
        Chunk chunk = event.getChunk();
        for (ClassInheritanceMultiMap<Entity> map : chunk.getEntityLists()) {
            if (map.isEmpty()) {
                continue;
            }
            for (Entity entity : map) {
                dropEntity(entity);
            }
        }
    }

    /** Drops all cached entities (keeps the tick handler registered). */
    public void clear() {
        this.attackers.clear();
        this.attackerStates.clear();
        this.players.clear();
        this.targets.clear();
        this.targetIndex.clear();
        this.searchScratch.clear();
        Arrays.fill(this.nearestTargets, null);
        this.digger.clear();
        this.retaliation.clear();
        this.pickup.clear();
        this.ticks = 0;
        this.worldTicks = 0;
        this.active = false;
    }

    /**
     * Clean shutdown of the militia in this world, used by {@code /militia off}: every tracked mob
     * stops hunting, loses the injected goals and is left in a calm vanilla state, while the
     * block damage memory of the digger is dropped as well. The world stays registered, so
     * {@code /militia on} can rebuild the militia on the next active tick.
     */
    public void disableMilitia() {
        for (int i = this.attackers.size() - 1; i >= 0; i--) {
            EntityLiving mob = this.attackers.get(i);
            if (mob == null) {
                continue;
            }
            // The seen target has to go first: otherwise clearing the attack target would restore
            // it right away and the mob would keep hunting with its vanilla AI.
            MilitiaAttacker state = this.attackerStates.get(mob);
            if (state != null) {
                state.seenTarget = null;
                state.resetFollow();
            }
            MilitiaEvents.removeMilitiaGoals(mob);
            mob.setAttackTarget(null);
            mob.setRevengeTarget(null);
            mob.getNavigator().clearPath();
            mob.extinguish();
        }
        clear();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onWorldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.START || event.world != this.world) {
            return;
        }
        run();
    }
}
