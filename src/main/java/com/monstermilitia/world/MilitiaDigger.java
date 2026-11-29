package com.monstermilitia.world;

import java.util.Iterator;
import java.util.Map;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/**
 * Digging/bridging strategy: chooses the next block towards the target and either attacks it,
 * bridges over a gap or steps up.
 *
 * <p>The vertical decision compares {@code dy} against a height threshold instead of against
 * the horizontal axis, so a mob no longer tries to climb a wall when the target is only one block
 * higher but far away. Bridging and teleporting are limited to {@code included_builders} and are
 * additionally throttled by {@code bridge_interval}, so a builder does not scaffold a whole tower
 * in a few ticks while the rest of the militia stands still.</p>
 *
 * <p>A mob only steps up when the destination is passable and the step block was really placed.
 * Before that every digging attempt of a builder teleported it one block up, even while the block
 * above was still solid, which left builders jittering inside the wall they were digging.</p>
 *
 * <p>An engineer with a tracked state climbs a staircase instead: one block up and one block to the
 * side, straight towards the target while it is outside the cells around the target's column and
 * around that column once it is inside. Every step is a normal one block jump with a cleared head
 * room, placed only on one of the four orthogonal neighbours of the block the mob stands on, so the
 * rest of the militia can follow the engineer up: no diagonal steps, no cube corners and no one wide
 * pillar straight above the mob itself. The steps are remembered for the whole world
 * ({@link MilitiaDiggerBase#routeSteps}), because the mobs that are not engineers build nothing and
 * the vanilla path finder never reports a staircase to a platform as a route: they walk the memory,
 * one step at a time ({@link #findRouteStep(EntityLiving)}), instead of standing in the cell below
 * the target. Blocks in the way are dug through like on any other path, protected blocks are left
 * alone.</p>
 *
 * <p>Digging and bridging only start when the world's reachability probe found no walkable path
 * ({@code MilitiaWorld#needsToDig}), so a mob with a free route leaves the terrain alone.
 * Creepers are handled here as well: they never dig or bridge, they ignite and blow the wall
 * up ({@link #igniteCreeper(EntityCreeper)}), see {@code creepers_explode_walls}.</p>
 *
 * <p>Crossing a bridge is a state machine on {@link MilitiaAttacker}: the builder walks onto a block
 * as soon as it is placed and waits on it until the next one is ready ({@code bridge_interval}),
 * instead of walking into the gap at full speed and falling. Gaps are lava, water deeper than one
 * block and drops of {@code FATAL_DROP} blocks or more; shallow dips are walked down.</p>
 */
public class MilitiaDigger extends MilitiaDiggerBase {

    /** Height difference (in blocks) from which the mob digs upwards instead of walking. */
    private static final int CLIMB_THRESHOLD = 1;

    /** Fall depth (in blocks) from which a gap ahead counts as fatal and has to be bridged. */
    private static final int FATAL_DROP = 10;

    /** Ticks a crossing may wait for a block/an arrival before the mob gives up. */
    private static final long BRIDGE_HOLD_TIMEOUT = 200L;

    /** Ticks a stair step may wait for a block before the mob gives up on the climb. */
    private static final long CLIMB_HOLD_TIMEOUT = 200L;

    /** Ticks the mob may spend walking onto a prepared stair step before it is put onto it. */
    private static final long CLIMB_WALK_TIMEOUT = 60L;

    /**
     * Distance (in blocks, XZ) within which the engineer takes the step into its own dug column
     * itself. It is the distance the world navigation stops at ({@link MilitiaWorld}), farther away
     * the mob is walked towards its target anyway and digging and walking must not fight each other.
     */
    private static final int STEP_REACH = 3;

    /** Ticks a stair step stays in the route memory of the world, counted from its placement. */
    private static final long ROUTE_MEMORY_TICKS = 2400L;

    /** Maximum number of stair steps remembered per world, the oldest entry is dropped first. */
    private static final int MAX_ROUTE_STEPS = 512;

    /** Distance (in blocks) a follower searches for the next stair step of an engineer. */
    private static final double ROUTE_SEARCH_DISTANCE = 12.0D;

    /**
     * The four horizontal neighbours a stair step may use, in clockwise order. Diagonal steps and
     * cube corners are not part of it: a mob cannot walk diagonally, so such a step would only be
     * usable by the engineer itself while the rest of the militia got stuck behind it.
     */
    private static final int[][] CLIMB_SIDES = {
            {1, 0}, {0, 1}, {-1, 0}, {0, -1}
    };

    public MilitiaDigger(MilitiaWorld sw) {
        super(sw);
    }

    public void process(EntityLiving mob, EntityLivingBase target) {
        process(mob, target, MonsterMilitiaMod.isEngineer(mob), null);
    }

    /** @deprecated use {@link #process(EntityLiving, EntityLivingBase, MilitiaAttacker)} */
    @Deprecated
    public void process(EntityLiving mob, EntityLivingBase target, boolean builder) {
        process(mob, target, builder, null);
    }

    /**
     * @param state militia state of the mob, provides the cached {@code included_builders} role and
     *              the {@code bridge_interval} timer, see {@link MilitiaAttacker#builder}
     */
    public void process(EntityLiving mob, EntityLivingBase target, MilitiaAttacker state) {
        process(mob, target, state.builder, state);
    }

    private void process(EntityLiving mob, EntityLivingBase target, boolean builder, MilitiaAttacker state) {
        int sx = MathHelper.floor(mob.posX);
        int sy = MathHelper.floor(mob.posY);
        int sz = MathHelper.floor(mob.posZ);
        int tx = MathHelper.floor(target.posX);
        int ty = MathHelper.floor(target.posY);
        int tz = MathHelper.floor(target.posZ);

        int dx = tx - sx;
        int dy = ty - sy;
        int dz = tz - sz;
        // The engineer works along the dominant axis towards the target. Only a column that holds
        // nothing to work on *and* does not even fit the mob (a one block high tunnel) is useless:
        // a target that is diagonal to the wall leaves the engineer standing at the corner with open
        // air in front of it while the column beside it is the wall to break. Plain open air is not
        // a reason to turn: the mob walks into that column itself, and an engineer that tunnelled
        // sideways next to its own corridor would be worse than the old behaviour.
        int xd = 0;
        int zd = 0;
        if (dx != 0 && dz != 0) {
            int cx = Integer.signum(dx);
            int cz = Integer.signum(dz);
            boolean preferX = Math.abs(dx) > Math.abs(dz);
            boolean deadEndX = !isWorkable(sx + cx, sy, sz) && !canStand(mob, sx + cx, sy, sz);
            boolean deadEndZ = !isWorkable(sx, sy, sz + cz) && !canStand(mob, sx, sy, sz + cz);
            if ((preferX ? deadEndX : deadEndZ) && (preferX ? !deadEndZ : !deadEndX)) {
                preferX = !preferX;
            }
            xd = preferX ? cx : 0;
            zd = preferX ? 0 : cz;
        } else if (dx != 0) {
            xd = (dx > 0) ? 1 : -1;
        } else {
            zd = (dz > 0) ? 1 : -1;
        }

        // A crossing owns the mob. Changing the height in the middle of it (the target jumped or
        // the mob slipped into the water) would cancel the hold and drop it off the planks, so the
        // vertical branches are skipped until the shore is reached.
        if (builder && state != null && state.bridging) {
            crossBridge(mob, state, sx, sy, sz, xd, zd);
            return;
        }

        boolean higher = dy > CLIMB_THRESHOLD;

        if (higher) {
            if (builder && isBridgeGap(sx, sy, sz)) {
                // The mob is standing in the air (fell off its last step): put the block under its
                // feet first, the stair step follows on the next pass, once it has solid ground.
                bridge(mob, state, sx, sy - 1, sz);
                return;
            }
            if (state == null || !builder) {
                // API callers without a tracked state and non-engineers keep the vertical tower:
                // only a tracked engineer has the hold goal that keeps it on a stair step.
                if (tryAttack(mob, sx, sy + 1, sz) || tryAttack(mob, sx, sy + 2, sz)) {
                    return;
                }
                if (!builder || !canStand(mob, sx, sy + 1, sz)) {
                    return;
                }
                // A block straight above the mob makes a one wide pillar only the mob itself could
                // climb. It is only placed when the rest of the militia can step onto it from the
                // side, otherwise the step goes to the side like the engineer's staircase.
                if (!hasSideNeighbour(sx, sy, sz)) {
                    bridge(mob, state, sx + xd, sy, sz + zd);
                    return;
                }
                // Place the step first: a failed placement (cooldown, protected block, ...) must not
                // leave the mob floating one block higher.
                if (bridge(mob, state, sx, sy, sz)) {
                    // The old path was computed for the previous height, so drop it and let the next
                    // navigation update start from the new position.
                    mob.getNavigator().clearPath();
                    mob.setPositionAndUpdate(sx + 0.5D, sy + 1, sz + 0.5D);
                }
                return;
            }
            climbStep(mob, state, sx, sy, sz, tx, tz);
            return;
        }

        if (state != null && state.climbing) {
            // The target is no longer above the mob: the staircase is not needed any more and the
            // normal digging/bridging/navigation behaviour takes over again.
            state.resetClimb();
            state.nextNav = 0L;
        }

        if (dy > 0) {
            if (builder && isBridgeGap(sx, sy, sz) && bridge(mob, state, sx, sy - 1, sz)) {
                return;
            }
            if (tryAttack(mob, sx + xd, sy + 1, sz + zd) || tryAttack(mob, sx, sy + 2, sz)
                    || tryAttack(mob, sx + xd, sy + 2, sz + zd)
                    || tryAttack(mob, sx + xd, sy, sz + zd)) {
                return;
            }
            if (stepThrough(mob, sx, sy, sz, xd, zd, tx, tz)) {
                return;
            }
            if (!builder) {
                return;
            }
            if (isFreePass(sx + xd, sy, sz + zd) && isFreePass(sx + xd, sy - 1, sz + zd)
                    && isFreePass(sx + xd, sy - 2, sz + zd)) {
                bridge(mob, state, sx + xd, sy, sz + zd);
                return;
            }
            // The target stands one block higher and the ground ahead is a real gap: the mob has to
            // cross it on its own level before it can take the step up.
            crossGap(mob, state, sx, sy, sz, xd, zd);
            return;
        }

        if (dy < 0) {
            if (tryAttack(mob, sx + xd, sy, sz + zd) || tryAttack(mob, sx, sy - 1, sz)
                    || tryAttack(mob, sx + xd, sy - 1, sz + zd)) {
                return;
            }
            if (stepThrough(mob, sx, sy, sz, xd, zd, tx, tz)) {
                return;
            }
            if (!builder) {
                return;
            }
            if (isBridgeGap(sx + xd, sy - 1, sz + zd)
                    && isFreePass(sx + xd, sy - 2, sz + zd)) {
                bridge(mob, state, sx + xd, sy, sz + zd);
                return;
            }
            // Same as above for the target that stands one block lower: the crossing keeps the mob's
            // level and the step down follows once the gap is closed.
            crossGap(mob, state, sx, sy, sz, xd, zd);
            return;
        }

        if (tryAttack(mob, sx + xd, sy + 1, sz + zd) || tryAttack(mob, sx + xd, sy, sz + zd)) {
            return;
        }
        if (stepThrough(mob, sx, sy, sz, xd, zd, tx, tz)) {
            return;
        }
        if (builder) {
            crossGap(mob, state, sx, sy, sz, xd, zd);
        }
    }

    /**
     * Follows the mob into the column it just dug through and, when even that does not work,
     * reaches one block further.
     *
     * <p>The digger only ever works on the column right in front of the mob, so a second column of a
     * thick obstacle is out of its reach. The mob used to be walked into its own hole by the world
     * navigation only, which is skipped within three blocks of the target, and by the vanilla melee
     * goal, which cannot path to a target that is sealed in. The player sits right behind the second
     * column and the engineer stands in front of its own hole doing nothing, so it takes the step
     * itself.</p>
     *
     * @return whether the mob walked in, damaged the next block or is already on its way
     */
    private boolean stepThrough(EntityLiving mob, int sx, int sy, int sz, int xd, int zd,
            int tx, int tz) {
        int tdx = tx - sx;
        int tdz = tz - sz;
        if (tdx * tdx + tdz * tdz > STEP_REACH * STEP_REACH) {
            // Farther away the world navigation walks the mob towards its target already: a step
            // order of the digger would only replace that path with a single block.
            return false;
        }
        int nx = sx + xd;
        int nz = sz + zd;
        if ((nx == tx && nz == tz) || isBridgeGap(nx, sy, nz) || !canStand(mob, nx, sy, nz)) {
            // The target itself, a churned up column that is not open yet or a gap of its own: there
            // is nothing to step into and the gap has to be bridged instead.
            return false;
        }
        if (mob.getNavigator().tryMoveToXYZ(nx + 0.5D, sy, nz + 0.5D, 1.0D)) {
            return true;
        }
        // Even the step into the hole was refused (the mob is in the air, the column belongs to
        // another mob, ...). Reach through the opening and hit the block behind it: from the centre
        // of the mob that block is barely more than one block away and it is the next one between
        // the mob and its target.
        int bx = sx + 2 * xd;
        int bz = sz + 2 * zd;
        return tryAttack(mob, bx, sy, bz) || tryAttack(mob, bx, sy + 1, bz);
    }

    /**
     * Starts or continues a crossing over the gap ahead.
     *
     * <p>Used by the horizontal branches for a gap that is not a liquid column: the block of the
     * next step is placed on the mob's own level, so a crossing works the same no matter whether the
     * target stands on the mob's height, one block above or one block below it. Without it an
     * engineer only bridged a gap on exactly the target's height and stood at the edge in every
     * other case, because the water branches of the two vertical paths never match a dry gap.</p>
     *
     * @return whether the column ahead is a gap and the crossing was driven
     */
    private boolean crossGap(EntityLiving mob, MilitiaAttacker state, int sx, int sy, int sz,
            int xd, int zd) {
        if (!isBridgeGap(sx + xd, sy, sz + zd)) {
            return false;
        }
        if (state == null) {
            // API callers that do not track their mobs keep the fire-and-forget behaviour: the
            // block is placed, the movement is left to their own AI.
            bridge(mob, null, sx + xd, sy - 1, sz + zd);
            return true;
        }
        crossBridge(mob, state, sx, sy, sz, xd, zd);
        return true;
    }

    /**
     * Builds and climbs one step of the engineers' staircase: one block up and one block to the
     * side, so the rest of the militia can follow the engineer up.
     *
     * <p>Every step block is one of the four horizontal neighbours of the block the mob stands on
     * and one block higher. Diagonal steps and cube corners are never used, a mob cannot walk
     * diagonally, and the mob never builds straight above itself: that one wide pillar would leave
     * the rest of the militia behind.</p>
     *
     * <p>The step leads straight towards the target's column while the mob is farther than one cell
     * away from it and circles that column afterwards, so a moving target never pulls the staircase
     * off the block the mob stands on. Blocks in the way are dug through, one hit per dig pass, like
     * the normal digging, so a thick platform is worked through instead of cancelling the climb;
     * protected blocks end the attempt when the hold goal times out.</p>
     *
     * <p>The mob walks onto each step by itself (a normal one block jump). Only when it does not make
     * it up within {@link #CLIMB_WALK_TIMEOUT} it is put onto the block it just placed, which is a
     * neighbouring column of the block it stands on.</p>
     *
     * <p>Every finished step is remembered in {@link MilitiaDiggerBase#routeSteps}, so the mobs of
     * the same world that are not engineers can walk the same staircase
     * ({@link #findRouteStep(EntityLiving)}).</p>
     */
    private void climbStep(EntityLiving mob, MilitiaAttacker state, int sx, int sy, int sz,
            int tx, int tz) {
        long now = this.sw.getWorld().getTotalWorldTime();
        if (!state.climbing) {
            // The gap under a falling mob was bridged above, so the feet level has solid ground.
            state.climbing = true;
            state.climbStepReady = false;
            state.climbStandX = sx;
            state.climbStandY = sy - 1;
            state.climbStandZ = sz;
            state.climbPrevX = sx;
            state.climbPrevZ = sz;
            state.climbTimeout = now + CLIMB_HOLD_TIMEOUT;
            state.climbWalkTimeout = 0L;
            // The hold goal starts on the next AI setup pass (up to three ticks), so stop the mob
            // right away: its melee goal must not walk it off the step it is standing on.
            holdInPlace(mob);
        }

        if (state.climbStepReady) {
            if (isOnBlock(mob, state.climbStepX, state.climbStepY + 1, state.climbStepZ)) {
                // Arrived: the step the mob just climbed is the block it stands on now.
                arrivedOnClimbStep(state);
                state.climbTimeout = now + CLIMB_HOLD_TIMEOUT;
                return;
            }
            if (now < state.climbWalkTimeout) {
                // Still walking onto the placed step, the navigator and the hold goal own the mob.
                return;
            }
            int px = MathHelper.floor(mob.posX);
            int py = MathHelper.floor(mob.posY);
            int pz = MathHelper.floor(mob.posZ);
            boolean near = Math.abs(px - state.climbStepX) <= 1
                    && Math.abs(pz - state.climbStepZ) <= 1
                    && Math.abs(py - (state.climbStepY + 1)) <= 1;
            if (!near || !canStand(mob, state.climbStepX, state.climbStepY + 1, state.climbStepZ)) {
                // The step became unusable while the mob was on its way, or the mob left the
                // staircase (pushed off, fell): drop the climb and let the next pass start over.
                if (MonsterMilitiaConfig.debug) {
                    MonsterMilitiaMod.LOGGER.debug("{} lost its stair step at x={} y={} z={}",
                            mob.getName(), state.climbStepX, state.climbStepY, state.climbStepZ);
                }
                state.resetClimb();
                state.climbDirection = -state.climbDirection;
                state.nextNav = 0L;
                return;
            }
            // The mob does not make it up by itself (pushed off, jump blocked): put it onto the step
            // it built. That step is the neighbouring column of the block it stands on, so this is a
            // one block hop and never a teleport through a block or over a gap.
            mob.getNavigator().clearPath();
            mob.setPositionAndUpdate(state.climbStepX + 0.5D, state.climbStepY + 1,
                    state.climbStepZ + 0.5D);
            arrivedOnClimbStep(state);
            state.climbTimeout = now + CLIMB_HOLD_TIMEOUT;
            return;
        }

        if (!isOnBlock(mob, state.climbStandX, state.climbStandY + 1, state.climbStandZ)) {
            // Half way to the next step (or pushed off the staircase): prepare nothing, the next step
            // would not be a neighbour of the block the mob stands on any more.
            return;
        }

        // The step level is taken from the block the mob stands on, never from its live position: a
        // mob that is still rising must not shift the whole staircase a block down.
        int bx = state.climbStandX;
        int by = state.climbStandY + 1;
        int bz = state.climbStandZ;
        int[] step = stairStep(state, bx, bz, tx, tz);
        int nx = step[0];
        int nz = step[1];

        if (!canStand(mob, nx, by + 1, nz)) {
            // Open the head room of the next step, one block per pass like the normal digging.
            if (digHeadroom(mob, nx, by + 1, nz)) {
                state.climbTimeout = now + CLIMB_HOLD_TIMEOUT;
            }
            if (!canStand(mob, nx, by + 1, nz)) {
                return;
            }
        }
        if (!isPassable(nx, by, nz) && !isFullCube(nx, by, nz)) {
            // A fence, slab or similar cannot carry the mob at full step height: dig it and place a
            // full step block in the next pass.
            if (tryAttack(mob, nx, by, nz)) {
                state.climbTimeout = now + CLIMB_HOLD_TIMEOUT;
            }
            return;
        }
        if (isPassable(nx, by, nz) && !bridge(mob, state, nx, by, nz)) {
            // The step waits for bridge_interval or a protected block: the hold goal keeps the mob
            // on its current step and gives up after CLIMB_HOLD_TIMEOUT.
            return;
        }

        // The step is ready: the mob walks onto it by itself, the hold goal only keeps the melee goal
        // away until it arrives.
        state.climbStepX = nx;
        state.climbStepY = by;
        state.climbStepZ = nz;
        state.climbStepReady = true;
        state.climbWalkTimeout = now + CLIMB_WALK_TIMEOUT;
        state.climbTimeout = now + CLIMB_HOLD_TIMEOUT;
        // The rest of the militia can only use the staircase if it knows about it, see
        // findRouteStep(EntityLiving).
        this.rememberRouteStep(nx, by, nz, now);
        mob.getNavigator().clearPath();
        mob.getNavigator().tryMoveToXYZ(nx + 0.5D, by + 1, nz + 0.5D, 1.0D);
    }

    /**
     * Remembers a finished stair step for the rest of the militia.
     *
     * <p>The oldest entry is dropped when the memory is full, so a long fight cannot grow it
     * without bound.</p>
     */
    private void rememberRouteStep(int x, int y, int z, long now) {
        if (this.routeSteps.size() >= MAX_ROUTE_STEPS) {
            BlockPos oldest = null;
            long oldestTick = Long.MAX_VALUE;
            for (Map.Entry<BlockPos, Long> entry : this.routeSteps.entrySet()) {
                if (entry.getValue() < oldestTick) {
                    oldestTick = entry.getValue();
                    oldest = entry.getKey();
                }
            }
            if (oldest != null) {
                this.routeSteps.remove(oldest);
            }
        }
        this.routeSteps.put(new BlockPos(x, y, z), now);
    }

    /**
     * @return the block of the next stair step a mob standing where it is may climb, or
     *         {@code null} when no engineer built one nearby
     *
     * <p>Mobs that are not engineers build nothing, and the vanilla path finder never reports a
     * staircase up to a platform as a route: it stops at the first cheap ground path, which is the
     * cell directly below the target. Such a mob therefore walks the steps an engineer placed, one
     * step at a time. A step is a full block whose top surface is at most two blocks below the feet
     * of the mob (then it is walked onto or dropped onto) and whose head room is free; steps of the
     * own column are skipped, because the mob is already standing on them.</p>
     *
     * <p>The closest step at the feet level wins, i.e. the mob joins the staircase where it stands
     * instead of running to its top. A "closer to the target" filter is deliberately missing: a mob
     * standing directly below a player on a platform has to be allowed to walk sideways to the foot
     * of the staircase first.</p>
     *
     * <p>Removed and damaged steps are dropped from the memory while it is scanned, as are entries
     * older than {@link #ROUTE_MEMORY_TICKS}.</p>
     */
    public BlockPos findRouteStep(EntityLiving mob) {
        if (this.routeSteps.isEmpty()) {
            return null;
        }
        long now = this.sw.getWorld().getTotalWorldTime();
        int feetY = MathHelper.floor(mob.posY);
        double rangeSq = ROUTE_SEARCH_DISTANCE * ROUTE_SEARCH_DISTANCE;
        BlockPos best = null;
        int bestLevel = Integer.MAX_VALUE;
        double bestDistance = Double.MAX_VALUE;
        Iterator<Map.Entry<BlockPos, Long>> it = this.routeSteps.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, Long> entry = it.next();
            BlockPos pos = entry.getKey();
            if (now - entry.getValue() > ROUTE_MEMORY_TICKS
                    || !isFullCube(pos.getX(), pos.getY(), pos.getZ())) {
                // Dug away, replaced by a player or too old: not part of a staircase any more.
                it.remove();
                continue;
            }
            int level = feetY - pos.getY();
            if (level < 0 || level > 2 || !canStand(mob, pos.getX(), pos.getY() + 1, pos.getZ())) {
                continue;
            }
            double dx = mob.posX - (pos.getX() + 0.5D);
            double dz = mob.posZ - (pos.getZ() + 0.5D);
            double distance = dx * dx + dz * dz;
            if (distance > rangeSq || distance < 0.01D) {
                // Out of reach, or the step the mob already stands on.
                continue;
            }
            if (level < bestLevel || (level == bestLevel && distance < bestDistance)) {
                bestLevel = level;
                bestDistance = distance;
                best = pos;
            }
        }
        return best;
    }

    /**
     * @return the horizontal destination of the next stair step: one of the four horizontal
     *         neighbours of the block the mob stands on, one block higher.
     *
     *         <p>Farther than one cell from the target's column the step goes straight towards the
     *         target along the dominant axis. Next to the column the engineer circles it: the last
     *         step direction is turned by 90 degrees (the way given by
     *         {@link MilitiaAttacker#climbDirection}) until the candidate is neither the target's own
     *         cell nor the block the mob came from. Every candidate is an orthogonal neighbour of
     *         {@code (sx, sz)}, so a step can never leave a gap, never cut a cube corner and never
     *         land two blocks away.</p>
     */
    private static int[] stairStep(MilitiaAttacker state, int sx, int sz, int tx, int tz) {
        int dx = tx - sx;
        int dz = tz - sz;
        if (Math.max(Math.abs(dx), Math.abs(dz)) > 1) {
            // Straight towards the target's column along one axis: no diagonal, no cube corner.
            if (Math.abs(dx) >= Math.abs(dz)) {
                return new int[]{sx + Integer.signum(dx), sz};
            }
            return new int[]{sx, sz + Integer.signum(dz)};
        }

        // Next to the column: keep circling it. The heading comes from the last step of this mob, so
        // the staircase stays where the engineer is instead of jumping around a moving target.
        int hx = state.climbStandX - state.climbPrevX;
        int hz = state.climbStandZ - state.climbPrevZ;
        if (hx == 0 && hz == 0) {
            // First step next to the column: the direction the climb was started in.
            hx = state.climbDirection;
        }
        for (int i = 0; i < CLIMB_SIDES.length; i++) {
            int cx = sx + hx;
            int cz = sz + hz;
            // Only the cells around the target's column: an orthogonal step can walk that ring all
            // the way round, and a step two cells away would be undone by the next pass.
            boolean onRing = Math.abs(cx - tx) <= 1 && Math.abs(cz - tz) <= 1;
            boolean targetCell = cx == tx && cz == tz;
            boolean previousCell = cx == state.climbPrevX && cz == state.climbPrevZ;
            if (onRing && !targetCell && !previousCell) {
                return new int[]{cx, cz};
            }
            // Turn by 90 degrees: clockwise for 1, the other way for -1.
            int rotatedX = -hz * state.climbDirection;
            int rotatedZ = hx * state.climbDirection;
            hx = rotatedX;
            hz = rotatedZ;
        }
        // Unreachable in practice (the loop rejects at most two of the four sides): step sideways
        // instead of ever returning the mob's own cell.
        if (Math.abs(dx) > Math.abs(dz)) {
            return new int[]{sx + Integer.signum(dx), sz};
        }
        if (dz != 0) {
            return new int[]{sx, sz + Integer.signum(dz)};
        }
        return new int[]{sx + state.climbDirection, sz};
    }

    /** Marks the prepared step as reached: it becomes the block the mob stands on. */
    private static void arrivedOnClimbStep(MilitiaAttacker state) {
        state.climbPrevX = state.climbStandX;
        state.climbPrevZ = state.climbStandZ;
        state.climbStandX = state.climbStepX;
        state.climbStandY = state.climbStepY;
        state.climbStandZ = state.climbStepZ;
        state.climbStepReady = false;
        state.climbWalkTimeout = 0L;
    }

    /** @return whether the mob's feet are on the given block, {@code y} is the feet level */
    private static boolean isOnBlock(EntityLiving mob, int x, int y, int z) {
        return mob.onGround
                && Math.abs(mob.posX - (x + 0.5D)) <= 0.5D
                && Math.abs(mob.posZ - (z + 0.5D)) <= 0.5D
                && Math.abs(mob.posY - y) < 0.2D;
    }

    /**
     * @return whether one of the four horizontal neighbours of the block is a full block on the same
     *         level, i.e. whether the rest of the militia could step onto a block placed there from
     *         the side. A block straight above a mob without such a neighbour is a one wide pillar
     *         only the mob itself can climb.
     */
    private boolean hasSideNeighbour(int x, int y, int z) {
        for (int[] side : CLIMB_SIDES) {
            if (isFullCube(x + side[0], y, z + side[1])) {
                return true;
            }
        }
        return false;
    }

    /**
     * Digs the head room of the next stair step, one block per dig pass.
     *
     * @return whether the block took damage, i.e. the climb is making progress
     */
    private boolean digHeadroom(EntityLiving mob, int x, int y, int z) {
        int height = Math.max(1, MathHelper.ceil(mob.height));
        for (int i = 0; i < height; i++) {
            if (!isPassable(x, y + i, z)) {
                return tryAttack(mob, x, y + i, z);
            }
        }
        return false;
    }

    /** @return whether the block is a full cube that can carry the next stair step */
    private boolean isFullCube(int x, int y, int z) {
        World world = this.sw.getWorld();
        BlockPos pos = new BlockPos(x, y, z);
        if (!world.isBlockLoaded(pos)) {
            return false;
        }
        IBlockState blockState = world.getBlockState(pos);
        return blockState.isFullCube();
    }

    /**
     * Drives one dig pass of a bridge crossing: places the next block and walks the mob onto it.
     *
     * <p>The mob is never left alone between two blocks. While the next block is not placed yet
     * (its {@code bridge_interval} did not pass, the block is protected, ...) the state stays in
     * the waiting mode: {@code bridgePlaced} is {@code false} and the hold goal of the mob holds
     * it on the last solid block. Only after a successful placement the step is handed to the
     * navigator. The crossing ends as soon as the column ahead is walkable again.</p>
     */
    private void crossBridge(EntityLiving mob, MilitiaAttacker state, int sx, int sy, int sz,
            int xd, int zd) {
        long now = this.sw.getWorld().getTotalWorldTime();
        if (state.bridgePlaced) {
            if (!isOnBridgeStep(mob, state)) {
                // Still walking onto the placed block, the bridge goal owns the movement.
                return;
            }
            state.bridgePlaced = false;
            // The block the mob just reached is the safe spot for the next wait.
            state.bridgeStandX = state.bridgeX;
            state.bridgeStandY = state.bridgeY;
            state.bridgeStandZ = state.bridgeZ;
        } else if (!state.bridging) {
            // First step of a crossing, the block under the mob is solid by definition.
            state.bridgeStandX = sx;
            state.bridgeStandY = sy - 1;
            state.bridgeStandZ = sz;
        }

        int nx = sx + xd;
        int nz = sz + zd;

        if (!isBridgeGap(nx, sy, nz)) {
            // Shore reached: give the movement back to the normal AI and navigation.
            state.resetBridge();
            state.nextNav = 0L;
            return;
        }

        state.bridging = true;
        state.bridgeX = nx;
        state.bridgeY = sy - 1;
        state.bridgeZ = nz;
        if (bridge(mob, state, nx, sy - 1, nz)) {
            state.bridgePlaced = true;
            state.bridgeTimeout = now + BRIDGE_HOLD_TIMEOUT;
            mob.getNavigator().clearPath();
            mob.getNavigator().tryMoveToXYZ(nx + 0.5D, sy, nz + 0.5D, 1.0D);
            return;
        }
        // The next block is not ready (bridge_interval) or cannot be placed at all: the mob stands
        // still on the last solid block and tries again on the next dig pass. The timeout is only
        // armed once, so a block that never becomes placeable makes the mob give up instead of
        // holding it forever.
        state.bridgePlaced = false;
        if (state.bridgeTimeout == 0L) {
            state.bridgeTimeout = now + BRIDGE_HOLD_TIMEOUT;
        }
        // The bridge goal starts on the next AI setup pass (up to three ticks), so stop the mob
        // right away: otherwise the melee goal walks it one more block towards the gap.
        holdInPlace(mob);
    }

    /** Stops the mob on the spot until the bridge goal takes over the movement. */
    private static void holdInPlace(EntityLiving mob) {
        mob.getNavigator().clearPath();
        // A move order onto the own position puts the move helper into its WAIT state.
        mob.getMoveHelper().setMoveTo(mob.posX, mob.posY, mob.posZ, 0.0D);
        mob.moveForward = 0.0F;
        mob.moveStrafing = 0.0F;
        mob.motionX = 0.0D;
        mob.motionZ = 0.0D;
    }

    /**
     * @return whether the column has to be bridged: lava, water deeper than one block or a drop
     *         the mob would not survive. Shallow dips are simply walked down by the vanilla
     *         navigator, so a mob does not build a bridge over every puddle.
     *
     * <p>Also used by the world when it probes whether the target can already be walked to: the
     * vanilla path finder treats water as expensive but passable, so a path across an ocean has to
     * be rejected by the militia itself, otherwise a builder would never start its bridge.</p>
     */
    public boolean isBridgeGap(int x, int y, int z) {
        if (!isPassable(x, y, z) || !isPassable(x, y - 1, z)) {
            // A wall (still being dug) or solid ground: the mob walks or steps up instead.
            return false;
        }
        if (isLava(x, y, z) || isLava(x, y - 1, z)) {
            return true; // lava is never waded through, no matter how shallow
        }
        if (isFreePass(x, y - 1, z) && isFreePass(x, y - 2, z)) {
            return true; // water/liquid too deep to walk through
        }
        for (int depth = 2; depth <= FATAL_DROP; depth++) {
            if (!isPassable(x, y - depth, z)) {
                return false; // the mob lands within FATAL_DROP blocks, so no bridge is needed
            }
        }
        return true; // nothing to land on for 10+ blocks: a fatal fall
    }

    /** @return whether the mob already stands on the step block of the current crossing */
    private static boolean isOnBridgeStep(EntityLiving mob, MilitiaAttacker state) {
        return MathHelper.floor(mob.posX) == state.bridgeX
                && MathHelper.floor(mob.posY) == state.bridgeY + 1
                && MathHelper.floor(mob.posZ) == state.bridgeZ;
    }

    /**
     * Places a bridge block with the per mob {@code bridge_interval} in mind.
     *
     * @param mob the placing mob, turned towards the block and animated by the base class
     * @param state militia state of the mob, {@code null} disables the throttle and uses the world
     *              wide fallback block (API callers that do not track their mobs)
     * @return whether a block was placed
     */
    private boolean bridge(EntityLiving mob, MilitiaAttacker state, int x, int y, int z) {
        long now = this.sw.getWorld().getTotalWorldTime();
        if (state != null && now < state.nextBridge) {
            return false;
        }
        // The material belongs to the mob: every builder picked its own block from bridge_blocks,
        // so a crossing keeps one material while different builders differ.
        if (!super.bridge(mob, x, y, z, (state == null) ? null : state.bridgeBlock)) {
            return false;
        }
        if (state != null) {
            state.nextBridge = now + MonsterMilitiaConfig.bridgeInterval;
        }
        return true;
    }

    /**
     * Ignites a militia creeper that cannot reach its target.
     *
     * <p>Creepers are never engineers ({@code included_builders}), they blow the obstacle
     * up instead. {@code EntityCreeper#ignite()} makes the creeper force its own fuse in every
     * update, so the regular vanilla explosion runs: the 30 tick fuse with the primed sound and the
     * swelling animation, the {@code mobGriefing} check of the explosion and the death of the
     * creeper. Only priming the fuse ({@code setCreeperState}) is not enough, because the vanilla
     * swell goal resets it as soon as the creeper loses sight of its target - which is exactly the
     * case a wall in front of the target creates.</p>
     *
     * @return whether the creeper is now burning its fuse
     */
    public boolean igniteCreeper(EntityCreeper creeper) {
        if (!MonsterMilitiaConfig.creepersExplodeWalls) {
            return false;
        }
        if (!creeper.world.getGameRules().getBoolean("mobGriefing")) {
            // Without mobGriefing the explosion would not open the wall, it would only kill the
            // creeper, so the militia keeps it alive as a regular melee attacker.
            return false;
        }
        if (!creeper.hasIgnited()) {
            creeper.ignite();
        }
        return true;
    }

    /**
     * @return whether the column holds something the engineer can work on, a block to dig or a gap
     *         to bridge, instead of plain walkable ground
     */
    private boolean isWorkable(int x, int y, int z) {
        return !isPassable(x, y, z) || isBridgeGap(x, y, z);
    }

    /** @return whether a mob of this height fits into the block column starting at {@code y} */
    private boolean canStand(EntityLiving mob, int x, int y, int z) {
        int height = Math.max(1, MathHelper.ceil(mob.height));
        for (int i = 0; i < height; i++) {
            if (!isPassable(x, y + i, z)) {
                return false;
            }
        }
        return true;
    }
}

