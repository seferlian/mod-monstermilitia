package com.monstermilitia.combat;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Fluid blocks the militia placed with a bucket, removed again after {@code hazard_fluid_ticks}.
 *
 * <p>A spilled fluid is a temporary weapon, not a new landscape: a lava bucket would otherwise
 * burn a hole into the base of a player forever (and a source block never disappears on its own).
 * The block is remembered together with the block that was actually placed, so the cleanup only
 * removes the fluid the mob spilled. A player who replaced the fluid with something else in the
 * meantime keeps that block.</p>
 *
 * <p>One instance belongs to one {@code MilitiaWorld} and is ticked from its world tick,
 * which also runs while the militia is off, so no fluid outlives the schedule.</p>
 */
public final class MilitiaHazards {

    private final World world;
    private final List<Hazard> hazards = new ArrayList<>();

    public MilitiaHazards(World world) {
        this.world = world;
    }

    /**
     * Remembers a fluid block for removal.
     *
     * @param pos    position of the placed fluid
     * @param expiry absolute world tick the block is removed at
     */
    public void watch(BlockPos pos, long expiry) {
        if (pos == null) {
            return;
        }
        IBlockState state = this.world.getBlockState(pos);
        Block block = state.getBlock();
        for (int i = 0, size = this.hazards.size(); i < size; i++) {
            Hazard known = this.hazards.get(i);
            if (known.pos.equals(pos)) {
                known.block = block;
                known.expiry = expiry;
                return;
            }
        }
        this.hazards.add(new Hazard(pos.toImmutable(), block, expiry));
    }

    /** Removes every fluid whose lifetime is over. Called once per world tick. */
    public void tick(long now) {
        for (int i = this.hazards.size() - 1; i >= 0; i--) {
            Hazard hazard = this.hazards.get(i);
            if (now < hazard.expiry) {
                continue;
            }
            this.hazards.remove(i);
            // Only the fluid of this spill goes: a block another entity placed meanwhile stays.
            if (this.world.getBlockState(hazard.pos).getBlock() == hazard.block) {
                this.world.setBlockToAir(hazard.pos);
            }
        }
    }

    /** One spilled fluid block and the tick it disappears at. */
    private static final class Hazard {

        private final BlockPos pos;
        private Block block;
        private long expiry;

        private Hazard(BlockPos pos, Block block, long expiry) {
            this.pos = pos;
            this.block = block;
            this.expiry = expiry;
        }
    }
}
