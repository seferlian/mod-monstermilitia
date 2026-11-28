package com.monstermilitia.world;

import net.minecraft.block.Block;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;

/**
 * Per mob militia state.
 *
 * <p>Mobs are registered once and then keep their state here, which avoids a per tick
 * {@code loadedEntityList} scan. All timers are absolute world ticks, so a
 * single subtraction is enough to decide whether a mob is due.</p>
 *
 * <p>The config dependent role flags ({@code included_builders}, {@code enable_xray_for},
 * {@code excluded_surface_attackers}) are cached here as well: they used to be recomputed with a
 * class list scan on every dig/navigation attempt. The cache is invalidated through
 * {@link #rolesVersion} whenever the config is reloaded.</p>
 */
public final class MilitiaAttacker {

    /** The managed mob, never {@code null}. */
    public final EntityLiving mob;
    /** Index inside the attacker list of the world, maintained by swap-remove. */
    public int index;
    /** Target requested through {@code addMilitiaMob}, used before the periodic search. */
    public EntityLivingBase preferredTarget;
    /**
     * Most recent target the mob has seen.
     *
     * <p>Line of sight only decides which target is <em>picked</em>. Once a mob of the militia has
     * seen a target it must not forget it again, but the vanilla target goals do exactly that: they
     * drop the attack target after 60 ticks without a sight check and as soon as it leaves their
     * follow range, and a wall or a sealed base produces both. The target is kept here until it
     * dies, leaves the world, is no longer allowed by the config or leaves
     * {@code aggro_range}/{@code aggro_vertical_range}, so the militia keeps digging towards the
     * player it has seen. A newly seen target replaces the remembered one, the militia always hunts
     * the most recent target.</p>
     */
    public EntityLivingBase seenTarget;
    /** Next tick this mob is looked at (cold mobs are skipped until then). */
    public long nextUpdate;
    /** Next tick a new target may be searched. */
    public long nextTargetSearch;
    /** Next tick the mob may dig or bridge. */
    public long nextDig;
    /** Next tick the mob may place a bridge block ({@code bridge_interval}). */
    public long nextBridge;
    /** Whether a walkable path to the target existed on the last reachability probe. */
    public boolean pathFree;
    /** Next tick the reachability of the target is probed again (runs the vanilla path finder). */
    public long nextPathCheck;
    /** Next tick the navigation may be updated. */
    public long nextNav;
    /** Whether the mob ever had its position sampled for the stall detection. */
    public boolean progressKnown;
    /** Position the mob had at {@link #progressSince}, compared against its current position. */
    public double progressX;
    public double progressY;
    public double progressZ;
    /** Tick the mob was last seen at a different position while a walkable route existed. */
    public long progressSince;
    /** Next tick daylight burn damage may be applied. */
    public long nextBurn;
    /** Next tick the hot/cold classification is recomputed. */
    public long nextHotCheck;
    /** Whether the mob was close to a player (or to its target) on its last update. */
    public boolean hot;

    /**
     * Whether the mob is crossing a bridge. While set, only the hold goal may move it and the
     * digger keeps the height unchanged, so a mob never walks off the last placed block.
     */
    public boolean bridging;
    /** Whether the next block of the crossing was placed and may be walked on. */
    public boolean bridgePlaced;
    /** Column of the next bridge block, {@code y} is the block below the feet of the mob. */
    public int bridgeX;
    public int bridgeY;
    public int bridgeZ;
    /** Solid block the mob stands on while it waits for the next bridge block. */
    public int bridgeStandX;
    public int bridgeStandY;
    public int bridgeStandZ;
    /** Tick the current step/wait is given up (blocked block, unreachable step). */
    public long bridgeTimeout;

    /**
     * Whether the mob is climbing the engineer's staircase. While set, only the hold goal may move
     * it and the digger prepares the next step instead of teleporting the mob straight up.
     */
    public boolean climbing;
    /** Solid block the mob stands on while it waits for the next stair step. */
    public int climbStandX;
    public int climbStandY;
    public int climbStandZ;
    /** Block of the prepared step, {@code y} is the block below the feet of the mob. */
    public int climbStepX;
    public int climbStepY;
    public int climbStepZ;
    /**
     * Whether the next stair step was placed and the mob may walk onto it. The mob climbs it by
     * itself, the hold goal only keeps the melee goal away.
     */
    public boolean climbStepReady;
    /** Column of the block the mob came from, so the staircase never steps straight back onto it. */
    public int climbPrevX;
    public int climbPrevZ;
    /** Tick the current stair step is given up (blocked column, no progress). */
    public long climbTimeout;
    /** Tick the prepared step is given up as unwalkable and the mob is put onto it. */
    public long climbWalkTimeout;
    /**
     * Turn direction of the staircase on the four horizontal neighbours of the mob's block:
     * {@code 1} clockwise, {@code -1} the other way. A climb that gave up is retried the other way
     * around, so a protected block on one side of the target's column does not stall the engineer
     * forever.
     */
    public int climbDirection = 1;

    /**
     * Follower mode: the mob is not an engineer, its target stands above it and no walkable route
     * exists, so it walks up the staircase an engineer of the same world built. The step it is
     * walking to is {@code followX/Y/Z} ({@code followY} is the step block, the feet are one block
     * above it), {@code followTimeout} is the tick the step is given up at.
     */
    public boolean following;
    public int followX;
    public int followY;
    public int followZ;
    /** Tick the followed step is given up (removed block, pushed off, no path). */
    public long followTimeout;
    /** Next tick the mob looks for a stair step of an engineer to follow. */
    public long nextFollow;

    /** Next tick the mob may throw an ender pearl ({@code ender_pearl_interval}). */
    public long nextPearl;
    /** Next tick the mob may spill a hazardous fluid bucket ({@code hazard_bucket_interval}). */
    public long nextLava;
    /** Next tick the mob may throw a lit TNT charge ({@code thrown_tnt_interval}). */
    public long nextTnt;
    /** Next tick the mob may fire the NTM gun in its main hand ({@code ntm_gun_interval}). */
    public long nextNtmGun;
    /** Next tick the mob may throw the NTM grenade in its off hand ({@code ntm_grenade_interval}). */
    public long nextNtmGrenade;
    /**
     * Whether the fire goal the NTM Community Edition adds to every mob holding one of its guns was
     * removed from this mob already. The goal fires a second time next to the compat and crashes on
     * belt fed guns, see {@code NtmCompat#suppressNativeFireTask}.
     */
    public boolean ntmFireTaskStripped;

    /**
     * Engineer: {@code included_builders} match that also won its {@code engineer_chance} roll,
     * cached until the config version changes. Digging and building are one role, an engineer does
     * both.
     */
    public boolean builder;
    /**
     * Block this mob builds its bridges with, picked from {@code bridge_blocks} when the mob is
     * registered and re-picked on every config reload, so different engineers use different
     * materials instead of one block for the whole world.
     */
    public Block bridgeBlock;
    /** {@code enable_xray_for} match, only used while {@code xray_attacks} is on. */
    public boolean xray;
    /** {@code excluded_surface_attackers} match, cached until the config version changes. */
    public boolean surfaceExcluded;
    /** Config version the role flags were computed for, {@code -1} forces a refresh. */
    public long rolesVersion = -1L;

    MilitiaAttacker(EntityLiving mob, int index) {
        this.mob = mob;
        this.index = index;
    }

    /** @return whether the mob still belongs to its world and is alive */
    public boolean isValid() {
        return !this.mob.isDead && this.mob.isEntityAlive();
    }

    /**
     * Leaves the bridge crossing state. The normal AI and navigation take over again, so this is
     * used when the shore is reached, when the mob stops being an engineer and when a crossing makes
     * no progress any more.
     */
    public void resetBridge() {
        this.bridging = false;
        this.bridgePlaced = false;
        this.bridgeTimeout = 0L;
    }

    /**
     * Leaves the stair climb state. The normal AI and navigation take over again, so this is used
     * when the target is not above the mob any more, when a walkable route exists, when the mob
     * stops being an engineer and when a step makes no progress any more.
     */
    public void resetClimb() {
        this.climbing = false;
        this.climbStepReady = false;
        this.climbTimeout = 0L;
        this.climbWalkTimeout = 0L;
    }

    /**
     * Leaves the follower mode and hands the mob back to the normal navigation. Used when the
     * followed step is reached or given up, and when the target is not above the mob any more.
     */
    public void resetFollow() {
        this.following = false;
        this.followTimeout = 0L;
    }
}

