package com.monstermilitia.world;

import com.monstermilitia.MonsterMilitiaConfig;
import com.monstermilitia.MonsterMilitiaMod;

import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.util.math.MathHelper;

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
        int xd = 0;
        int zd = 0;
        if (Math.abs(dx) > Math.abs(dz)) {
            xd = (dx > 0) ? 1 : -1;
        } else {
            zd = (dz > 0) ? 1 : -1;
        }

        // A crossing owns the mob. Changing the height in the middle of it (the target jumped or
        // the mob slipped into the water) would cancel the hold and drop it off the planks, so the
        // vertical branches are skipped until the shore is reached.
        if (builder && state != null && state.bridging) {
            crossBridge(mob, state, sx, sy, sz, tx, tz);
            return;
        }

        boolean higher = dy > CLIMB_THRESHOLD;

        if (higher) {
            if (builder && isBridgeGap(sx, sy, sz) && bridge(mob, state, sx, sy - 1, sz)) {
                return;
            }
            if (tryAttack(mob, sx, sy + 1, sz) || tryAttack(mob, sx, sy + 2, sz)) {
                return;
            }
            if (!builder || !canStand(mob, sx, sy + 1, sz)) {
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

        if (dy > 0) {
            if (builder && isBridgeGap(sx, sy, sz) && bridge(mob, state, sx, sy - 1, sz)) {
                return;
            }
            if (tryAttack(mob, sx + xd, sy + 1, sz + zd) || tryAttack(mob, sx, sy + 2, sz)
                    || tryAttack(mob, sx + xd, sy + 2, sz + zd)
                    || tryAttack(mob, sx + xd, sy, sz + zd)) {
                return;
            }
            if (builder && isFreePass(sx + xd, sy, sz + zd) && isFreePass(sx + xd, sy - 1, sz + zd)
                    && isFreePass(sx + xd, sy - 2, sz + zd)) {
                bridge(mob, state, sx + xd, sy, sz + zd);
            }
            return;
        }

        if (dy < 0) {
            if (tryAttack(mob, sx + xd, sy, sz + zd) || tryAttack(mob, sx, sy - 1, sz)
                    || tryAttack(mob, sx + xd, sy - 1, sz + zd)) {
                return;
            }
            if (builder && isBridgeGap(sx + xd, sy - 1, sz + zd)
                    && isFreePass(sx + xd, sy - 2, sz + zd)) {
                bridge(mob, state, sx + xd, sy, sz + zd);
            }
            return;
        }

        if (tryAttack(mob, sx + xd, sy + 1, sz + zd) || tryAttack(mob, sx + xd, sy, sz + zd)) {
            return;
        }
        if (!builder || !isBridgeGap(sx + xd, sy, sz + zd)) {
            return;
        }
        if (state == null) {
            // API callers that do not track their mobs keep the fire-and-forget behaviour: the
            // block is placed, the movement is left to their own AI.
            bridge(mob, null, sx + xd, sy - 1, sz + zd);
            return;
        }
        crossBridge(mob, state, sx, sy, sz, tx, tz);
    }

    /**
     * Drives one dig pass of a bridge crossing: places the next block and walks the mob onto it.
     *
     * <p>The mob is never left alone between two blocks. While the next block is not placed yet
     * (its {@code bridge_interval} did not pass, the block is protected, ...) the state stays in
     * the waiting mode: {@code bridgePlaced} is {@code false} and the bridge goal of the mob holds
     * it on the last solid block. Only after a successful placement the step is handed to the
     * navigator. The crossing ends as soon as the column ahead is walkable again.</p>
     */
    private void crossBridge(EntityLiving mob, MilitiaAttacker state, int sx, int sy, int sz,
            int tx, int tz) {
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

        int xd = 0;
        int zd = 0;
        if (Math.abs(tx - sx) > Math.abs(tz - sz)) {
            xd = (tx > sx) ? 1 : -1;
        } else {
            zd = (tz > sz) ? 1 : -1;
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

